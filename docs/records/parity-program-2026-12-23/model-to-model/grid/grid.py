# grid.py: the use-case grid of model to model. A row is a way a mapping fills the property p of T; a column is a way
# the property is read. It writes, for every cell:
#   grid.q            lite's questions, of JSON records (J) and of tables (T), for the ask tool
#   pure/<Row>.pure   the same questions for legend-pure itself (//tools/reference:pure_ask): Pure's own answers
#   eng/j.pure, args  the fetched and checked cells as services, for legend-engine's runner
#   cells.json        what each cell is, for compare.py
import json, os, re
HERE = os.path.dirname(os.path.abspath(__file__)) + '/'
PEOPLE = [dict(id=1, first='Ann', last='Lee', firm=dict(name='Acme', city='Rome'),
               orders=[dict(id=11, item='pen', qty=2, note='red', maker=dict(name='Bic'),
                            parts=[dict(name='nib'), dict(name='cap')]),
                       dict(id=12, item='ink', qty=1)]),
          dict(id=2, first='Bob', last='Ray', orders=[]),
          dict(id=3, first='Cy', last='Fox', firm=dict(name='Bolt', city='Oslo'),
               orders=[dict(id=31, item='cup', qty=30, maker=dict(name='Ikea'), parts=[dict(name='lid')])]),
          dict(id=4, first='Di', last='Orr', orders=[dict(id=41, item='box', qty=5, note='big')])]
# The same people as a careless source holds them: a value that must be there missing (None), an object named that is
# not there (gone), a row twice. No oracle answers these: what is recorded is what lite answers.
DIRTY = [dict(id=1, first='Ann', last='Lee', firm=dict(name='Acme', city='Rome'),
              orders=[dict(id=11, item='pen', qty=2, note='red', maker=dict(name='Bic'),
                           parts=[dict(name='nib'), dict(name=None), dict(name='nib')]),
                      dict(id=12, item=None, qty=None),
                      dict(id=13, item='pen', qty=2, note='red', maker=dict(name='Bic'))]),
         dict(id=2, first='Bob', last='Ray', orders=[]),
         dict(id=3, first='Cy', last='Fox', firm=dict(name='Bolt', city=None),
              orders=[dict(id=31, item='cup', qty=0, maker=dict(name='Ikea'), parts=[dict(name='lid')])]),
         dict(id=4, first='Di', last='Orr', orders=[dict(id=41, item='box', qty=5, note='big',
                                                         maker=dict(name='Gone', gone=True))]),
         dict(id=5, first=None, last='Poe', firm=dict(name='Zed', city='x', gone=True),
              orders=[dict(id=51, item='ink', qty=1)])]


def records(people):
    """The people as a JSON document: an object that is gone is null, a missing value of a person is left out."""
    def held(x, top=False):
        if isinstance(x, list):
            return [held(i, top) for i in x]
        if isinstance(x, dict):
            return None if x.get('gone') else {k: held(v) for k, v in x.items() if not (top and v is None)}
        return x
    return json.dumps(held(people, True), separators=(',', ':'))


SRC = '''Class ask::S { id: Integer[1]; first: String[1]; last: String[1]; firm: ask::SF[0..1]; orders: ask::SO[*]; }
Class ask::SF { name: String[1]; city: String[1]; }
Class ask::SO { id: Integer[1]; item: String[1]; qty: Integer[1]; note: String[0..1]; maker: ask::SM[0..1]; parts: ask::SP[*]; }
Class ask::SM { name: String[1]; }
Class ask::SP { name: String[1]; }
'''


def T(ptype):
    return 'Class ask::T { k: Integer[1]; p: %s; }' % ptype


def tset(line, more=''):
    return '*ask::T: Pure { ~src ask::S k: $src.id, p: %s }%s' % (line, ' ' + more if more else '')


F = ' Class ask::F { nm: String[1]; city: String[1]; }'
FSET = '*ask::F: Pure { ~src ask::SF nm: $src.name, city: $src.city }'
O = ' Class ask::O { item: String[1]; qty: Integer[1]; note: String[0..1]; }'
OSET = '*ask::O: Pure { ~src ask::SO item: $src.item, qty: $src.qty, note: $src.note }'
FSUB = [('nm', 's'), ('city', 's')]
OSUB = [('item', 's'), ('qty', 'i'), ('note', 's?')]
UNION = 'meta::pure::router::operations::union_OperationSetImplementation_1__SetImplementation_MANY_'

# name, what it is in plain words, kind of p, classes, sets, options
#   kind: value | maybe | values | object | objects;  t: s (text), i (whole number), e (enumeration)
#   sub: the plain properties of p's class;  lit: a value some object has, for the filter
#   made: a ^Class is written (legend-engine cannot run it);  fn: a function of the model
ROWS = [
 ('Plain', 'a plain value', 'value', T('String[1]'), tset('$src.first'), dict(t='s', lit="'Cy'")),
 ('Computed', 'a value worked out', 'value', T('String[1]'), tset("$src.first + ' ' + $src.last"), dict(t='s', lit="'Cy Fox'")),
 ('Chosen', 'a value chosen by a condition', 'value', T('String[1]'), tset("if($src.id > 2, |'big', |'small')"), dict(t='s', lit="'big'")),
 ('Number', 'a number worked out', 'value', T('Integer[1]'), tset('$src.id * 10'), dict(t='i', lit='30')),
 ('Maybe', "a value of an object that may not be there", 'maybe', T('String[0..1]'), tset('$src.firm.name'), dict(t='s', lit="'Bolt'")),
 ('Enum', 'a value through an enumeration mapping', 'value', 'Enum ask::Sz { Small, Big } ' + T('ask::Sz[1]'),
  tset('EnumerationMapping SZ: $src.id') + ' ask::Sz: EnumerationMapping SZ { Small: [1, 2], Big: [3, 4] }', dict(t='e', lit='ask::Sz.Big')),
 ('Function', "a function of the project", 'value', T('String[1]'), tset('ask::full($src)'),
  dict(t='s', lit="'Cy Fox'", fn="function ask::full(s: ask::S[1]): String[1] { $s.first + ' ' + $s.last }")),
 ('Values', "a list of plain values", 'values', T('String[*]'), tset('$src.orders.item'), dict(t='s', lit="'pen'")),
 ('Count', "how many a list holds", 'value', T('Integer[1]'), tset('$src.orders->size()'), dict(t='i', lit='2')),
 ('Sum', "a sum over a list", 'value', T('Integer[1]'), tset('$src.orders.qty->sum()'), dict(t='i', lit='30')),
 ('Joined', "a list's values joined", 'value', T('String[1]'), tset("$src.orders.item->joinStrings(',')"), dict(t='s', lit="'cup'")),
 ('Object', 'an object through another set', 'object', T('ask::F[0..1]') + F, tset('$src.firm', FSET), dict(sub=FSUB, lit="'Bolt'")),
 ('List', 'a list of objects through another set', 'objects', T('ask::O[*]') + O, tset('$src.orders', OSET), dict(sub=OSUB, lit="'pen'")),
 ('Kept', 'a filtered list of objects', 'objects', T('ask::O[*]') + O, tset('$src.orders->filter(o|$o.qty > 1)', OSET), dict(sub=OSUB, lit="'pen'")),
 ('Deep', 'objects that hold objects', 'objects',
  T('ask::O[*]') + ' Class ask::O { item: String[1]; maker: ask::K[0..1]; } Class ask::K { nm: String[1]; }',
  tset('$src.orders', '*ask::O: Pure { ~src ask::SO item: $src.item, maker: $src.maker } *ask::K: Pure { ~src ask::SM nm: $src.name }'),
  dict(sub=[('item', 's')], deep=('maker', 'nm', False), lit="'pen'")),
 ('Nested', 'objects that hold a list of objects', 'objects',
  T('ask::O[*]') + ' Class ask::O { item: String[1]; parts: ask::P[*]; } Class ask::P { nm: String[1]; }',
  tset('$src.orders', '*ask::O: Pure { ~src ask::SO item: $src.item, parts: $src.parts } *ask::P: Pure { ~src ask::SP nm: $src.name }'),
  dict(sub=[('item', 's')], deep=('parts', 'nm', True), lit="'pen'")),
 ('Made', 'an object made in the line, ^Class', 'object', T('ask::F[1]') + F,
  tset("^ask::SF(name = $src.first + '!', city = $src.last)", FSET), dict(sub=FSUB, lit="'Cy!'", made=True)),
 ('MadeMaybe', 'an object made for some', 'object', T('ask::F[0..1]') + F,
  tset("if($src.id > 2, |^ask::SF(name = $src.first, city = 'x'), |[])", FSET), dict(sub=FSUB, lit="'Cy'", made=True)),
 ('MadeEach', "an object made for each item of a list", 'objects', T('ask::O[*]') + O,
  tset("$src.orders->map(o|^ask::SO(id = $o.id, item = $o.item + '!', qty = $o.qty * 2))", OSET), dict(sub=OSUB, lit="'pen!'", made=True)),
 ('MadeEachOwner', "an object made for each item, with the owner's values", 'objects',
  'Class ask::SL { owner: String[1]; item: String[1]; } ' + T('ask::L[*]') + ' Class ask::L { owner: String[1]; item: String[1]; }',
  tset("$src.orders->map(o|^ask::SL(owner = $src.first, item = $o.item))", '*ask::L: Pure { ~src ask::SL owner: $src.owner, item: $src.item }'),
  dict(sub=[('owner', 's'), ('item', 's')], lit="'Ann'", made=True)),
 ('Starred', "legend-engine's property*: an object for each item", 'objects',
  T('ask::E[*]') + ' Class ask::E { owner: String[1]; item: String[1]; }',
  tset('$src', '*ask::E: Pure { ~src ask::S owner: $src.first, item*: $src.orders.item }'),
  dict(sub=[('owner', 's'), ('item', 's')], lit="'Ann'", star=True, like='MadeEachOwner')),
 ('SetFilter', "a set that keeps only some of its source", 'value', T('String[1]'),
  '*ask::T: Pure { ~src ask::S ~filter $src.id != 3 k: $src.id, p: $src.first }', dict(t='s', lit="'Di'")),
 ('Union', 'a union of two sets', 'value', T('String[1]'),
  '*ask::T: Operation { %s(a, b) } ask::T[a]: Pure { ~src ask::S ~filter $src.id <= 2 k: $src.id, p: $src.first }'
  ' ask::T[b]: Pure { ~src ask::S ~filter $src.id > 2 k: $src.id, p: $src.last }' % UNION, dict(t='s', lit="'Fox'")),
 ('Chain', 'a mapping over a mapping', 'value', 'Class ask::Mid { id: Integer[1]; nm: String[1]; } ' + T('String[1]'),
  "*ask::T: Pure { ~src ask::Mid k: $src.id, p: $src.nm }",
  dict(t='s', lit="'Cy?'", chain="*ask::Mid: Pure { ~src ask::S id: $src.id, nm: $src.first + '?' }",
       flat="*ask::T: Pure { ~src ask::S k: $src.id, p: $src.first + '?' }")),
 ('ChainList', 'a mapping over a mapping, a list', 'objects',
  'Class ask::Mid { id: Integer[1]; os: ask::MO[*]; } Class ask::MO { it: String[1]; n: Integer[1]; } '
  + T('ask::O[*]') + ' Class ask::O { item: String[1]; qty: Integer[1]; }',
  "*ask::T: Pure { ~src ask::Mid k: $src.id, p: $src.os } *ask::O: Pure { ~src ask::MO item: $src.it, qty: $src.n }",
  dict(sub=[('item', 's'), ('qty', 'i')], lit="'pen?'",
       chain="*ask::Mid: Pure { ~src ask::S id: $src.id, os: $src.orders } *ask::MO: Pure { ~src ask::SO it: $src.item + '?', n: $src.qty }",
       flat="*ask::T: Pure { ~src ask::S k: $src.id, p: $src.orders } *ask::O: Pure { ~src ask::SO item: $src.item + '?', qty: $src.qty }")),
]


def tree(kind, o):
    if kind in ('value', 'maybe', 'values'):
        return 'k, p'
    subs = ', '.join(n for n, _ in o['sub'])
    if 'deep' in o:
        subs += ', %s{%s}' % o['deep'][:2]
    return 'k, p{%s}' % subs


def fetch(t, checked=False, of='ask::T.all()'):
    return '%s->graphFetch%s(#{ask::T{%s}}#)->serialize(#{ask::T{%s}}#)' % (of, 'Checked' if checked else '', t, t)


def ways(kind, o):
    """The ways a row is read: (name, lite's query, how Pure is asked, what the query is in Pure)."""
    t = tree(kind, o)
    lit = o['lit']
    first = o['sub'][0][0] if 'sub' in o else None
    out = [('fetch', fetch(t), 'objects', 'ask::T.all()'),
           ('checked', fetch(t, checked=True), 'engine', None),
           ('first2', fetch(t, of='ask::T.all()->sortBy(t|$t.k)->take(2)'), 'objects', 'ask::T.all()->sortBy(t|$t.k)->take(2)')]
    if kind in ('value', 'maybe', 'values'):
        cols = "ask::T.all()->project([t|$t.k, t|$t.p], ['k', 'p'])"
    else:
        cols = "ask::T.all()->project([t|$t.k, t|$t.p.%s], ['k', 'v'])" % first
    out.append(('cols', cols, 'rows', cols))
    if kind in ('object', 'objects') and len(o['sub']) > 1:
        two = "ask::T.all()->project([t|$t.k, t|$t.p.%s, t|$t.p.%s], ['k', 'v', 'w'])" % (first, o['sub'][1][0])
        # Pure's own project pairs every value of one column with every value of the other; over tables legend-engine
        # reads the two of the same object, and so does lite: the oracle is each object's own pair
        out.append(('cols2', two, 'pairs', 'ask::T.all()'))
    if 'deep' in o:
        deep = "ask::T.all()->project([t|$t.k, t|$t.p.%s.%s], ['k', 'v'])" % o['deep'][:2]
        # as over tables: a row for each object of the list, with nothing where it holds none
        out.append(('colsDeep', deep, 'deeprows', 'ask::T.all()'))
    cond = {'value': '$t.p == %s' % lit, 'maybe': '$t.p == %s' % lit, 'values': '$t.p->exists(v|$v == %s)' % lit,
            'object': '$t.p.%s == %s' % (first, lit), 'objects': '$t.p->exists(o|$o.%s == %s)' % (first, lit)}[kind]
    out.append(('filter', "ask::T.all()->filter(t|%s)->project([t|$t.k], ['k'])" % cond, 'keys', 'ask::T.all()->filter(t|%s)' % cond))
    if kind in ('maybe', 'object', 'values', 'objects'):
        none = "ask::T.all()->filter(t|$t.p->isEmpty())"
        out.append(('none', none + "->project([t|$t.k], ['k'])", 'keys', none))
    if kind in ('values', 'objects'):
        size = "ask::T.all()->project([t|$t.k, t|$t.p->size()], ['k', 'n'])"
        out.append(('size', size, 'rows', size))
    if kind in ('value', 'maybe'):
        by = "ask::T.all()->groupBy([t|$t.p], [agg(t|$t.k, y|$y->count())], ['p', 'n'])"
        out.append(('grouped', by, 'rows', by))
    return out


# ---- lite: grid.q --------------------------------------------------------------------------------------------------
DB = ('Database ask::DB ( Table PE (ID INTEGER PRIMARY KEY, FI VARCHAR(20), LA VARCHAR(20), FN VARCHAR(20))'
      ' Table FI (NAME VARCHAR(20) PRIMARY KEY, CITY VARCHAR(20))'
      ' Table ORD (ID INTEGER PRIMARY KEY, PID INTEGER, ITEM VARCHAR(20), QTY INTEGER, NOTE VARCHAR(20), MN VARCHAR(20))'
      ' Table MK (NAME VARCHAR(20) PRIMARY KEY)'
      ' Table PT (ID INTEGER PRIMARY KEY, OID INTEGER, NAME VARCHAR(20))'
      ' Join PF (PE.FN = FI.NAME) Join PO (PE.ID = ORD.PID) Join OM (ORD.MN = MK.NAME) Join OP (ORD.ID = PT.OID) )')
LOW = '''  *ask::S[s]: Relational { ~primaryKey ([ask::DB]PE.ID) ~mainTable [ask::DB]PE id: [ask::DB]PE.ID, first: [ask::DB]PE.FI, last: [ask::DB]PE.LA, firm[f]: [ask::DB]@PF, orders[o]: [ask::DB]@PO }
  *ask::SF[f]: Relational { ~primaryKey ([ask::DB]FI.NAME) ~mainTable [ask::DB]FI name: [ask::DB]FI.NAME, city: [ask::DB]FI.CITY }
  *ask::SO[o]: Relational { ~primaryKey ([ask::DB]ORD.ID) ~mainTable [ask::DB]ORD id: [ask::DB]ORD.ID, item: [ask::DB]ORD.ITEM, qty: [ask::DB]ORD.QTY, note: [ask::DB]ORD.NOTE, maker[m]: [ask::DB]@OM, parts[pt]: [ask::DB]@OP }
  *ask::SM[m]: Relational { ~primaryKey ([ask::DB]MK.NAME) ~mainTable [ask::DB]MK name: [ask::DB]MK.NAME }
  *ask::SP[pt]: Relational { ~primaryKey ([ask::DB]PT.ID) ~mainTable [ask::DB]PT name: [ask::DB]PT.NAME }
'''


def seed(m, people=PEOPLE):
    v = lambda x: 'null' if x is None else str(x)
    out = ['@@seed ' + m]
    for p in people:
        out.append('PE|%s|%s|%s|%s' % (p['id'], v(p['first']), p['last'], v((p.get('firm') or {}).get('name'))))
    for p in people:
        firm = p.get('firm')
        if firm and not firm.get('gone') and 'FI|%s|%s' % (firm['name'], v(firm['city'])) not in out:
            out.append('FI|%s|%s' % (firm['name'], v(firm['city'])))
        for o in p['orders']:
            maker = o.get('maker')
            if maker and not maker.get('gone') and 'MK|%s' % maker['name'] not in out:
                out.append('MK|%s' % maker['name'])
            out.append('ORD|%s|%s|%s|%s|%s|%s' % (o['id'], p['id'], v(o['item']), v(o['qty']), v(o.get('note')),
                                                  v((maker or {}).get('name'))))
            for i, part in enumerate(o.get('parts', [])):
                out.append('PT|%s|%s|%s' % (o['id'] * 10 + i, o['id'], v(part['name'])))
    return out


def lite(people=PEOPLE, to='grid.q'):
    out = ['The use-case grid of model to model: a way to fill the property p of T, read every way, of records (J) and '
           'of tables (T).']
    for name, _, kind, cls, sets, o in ROWS:
        for way in 'JT':
            m = name + way
            if way == 'T':
                out += seed(m, people)
            fn = '\n' + o['fn'] if 'fn' in o else ''
            low = LOW if way == 'T' else ''
            stores = [] if way == 'T' else ["json: #{ JsonModelConnection { class: ask::S; url: 'data:application/json,%s'; } }#"
                                            % records(people)]
            if 'chain' in o:
                stores.append('mc: #{ ModelChainConnection { mappings: [ ask::M1 ]; } }#')
                maps = 'Mapping ask::M1\n(\n  %s\n%s)\nMapping ask::M\n(\n  %s\n)' % (o['chain'], low, sets)
            else:
                maps = 'Mapping ask::M\n(\n  %s\n%s)' % (sets, low)
            conn = ', ModelStore: [ %s ]' % ', '.join(stores) if stores else ''
            out += ['@@model ' + m, '###Pure', SRC + cls + fn, '###Mapping', maps,
                    '###Relational', DB if way == 'T' else 'Database ask::DB ()', '###Connection',
                    'RelationalDatabaseConnection ask::C { store: ask::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }',
                    '###Runtime', 'Runtime ask::RT { mappings: [ ask::M%s ]; connections: [ ask::DB: [ c: ask::C ]%s ]; }'
                    % (', ask::M1' if 'chain' in o else '', conn)]
            for q, text, _, _ in ways(kind, o):
                out += ['@@q %s %s ask::RT' % (m, q), text]
    open(HERE + to, 'w').write('\n'.join(out) + '\n')


# ---- the same grid, the people from records and their orders from tables: grid.mixed.q ---------------------------
SRCX = '''Class ask::S { id: Integer[1]; first: String[1]; last: String[1]; firm: ask::SF[0..1]; }
Class ask::SF { name: String[1]; city: String[1]; }
Class ask::SO { id: Integer[1]; pid: Integer[0..1]; item: String[1]; qty: Integer[1]; note: String[0..1]; maker: ask::SM[0..1]; parts: ask::SP[*]; }
Class ask::SM { name: String[1]; }
Class ask::SP { name: String[1]; }
Association ask::SOrd { owner: ask::S[0..1]; orders: ask::SO[*]; }
Class ask::R { id: Integer[1]; first: String[1]; last: String[1]; firm: ask::RF[0..1]; }
Class ask::RF { name: String[1]; city: String[1]; }
'''
LOWX = '''  *ask::S[s]: Pure { ~src ask::R id: $src.id, first: $src.first, last: $src.last, firm: $src.firm }
  *ask::SF: Pure { ~src ask::RF name: $src.name, city: $src.city }
  *ask::SO[o]: Relational { ~primaryKey ([ask::DB]ORD.ID) ~mainTable [ask::DB]ORD id: [ask::DB]ORD.ID, pid: [ask::DB]ORD.PID, item: [ask::DB]ORD.ITEM, qty: [ask::DB]ORD.QTY, note: [ask::DB]ORD.NOTE, maker[m]: [ask::DB]@OM, parts[pt]: [ask::DB]@OP }
  *ask::SM[m]: Relational { ~primaryKey ([ask::DB]MK.NAME) ~mainTable [ask::DB]MK name: [ask::DB]MK.NAME }
  *ask::SP[pt]: Relational { ~primaryKey ([ask::DB]PT.ID) ~mainTable [ask::DB]PT name: [ask::DB]PT.NAME }
  ask::SOrd: XStore { orders[s, o]: $this.id == $that.pid }
'''


def mixed():
    """A person is a record, an order a row of a table, and an association joins the two. No oracle answers these
    apart: where lite answers, the answer is the grid's own."""
    out = ['The use-case grid of model to model, the people from records and their orders from tables (X).']
    people = json.dumps([{k: v for k, v in p.items() if k != 'orders'} for p in PEOPLE], separators=(',', ':'))
    for name, _, kind, cls, sets, o in ROWS:
        if 'chain' in o:
            continue
        m = name + 'X'
        fn = '\n' + o['fn'] if 'fn' in o else ''
        out += seed(m)
        out += ['@@model ' + m, '###Pure', SRCX + cls + fn, '###Mapping', 'Mapping ask::M\n(\n  %s\n%s)' % (sets, LOWX),
                '###Relational', DB, '###Connection',
                'RelationalDatabaseConnection ask::C { store: ask::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }',
                '###Runtime', "Runtime ask::RT { mappings: [ ask::M ]; connections: [ ask::DB: [ c: ask::C ], ModelStore: "
                "[ json: #{ JsonModelConnection { class: ask::R; url: 'data:application/json,%s'; } }# ] ]; }" % people]
        for q, text, _, _ in ways(kind, o):
            out += ['@@q %s %s ask::RT' % (m, q), text]
    open(HERE + 'grid.mixed.q', 'w').write('\n'.join(out) + '\n')


# ---- Pure itself: pure/<Row>.pure ---------------------------------------------------------------------------------
IMPORTS = '''import meta::pure::mapping::*;
import meta::core::runtime::*;
import meta::external::store::model::*;
import meta::pure::graphFetch::execution::*;
import ask::*;
'''


def inst(cls, d, lists):
    parts = []
    for k, v in d.items():
        if isinstance(v, dict):
            parts.append('%s=%s' % (k, inst(lists[k], v, lists)))
        elif isinstance(v, list):
            if v:
                parts.append('%s=[%s]' % (k, ', '.join(inst(lists[k], x, lists) for x in v)))
        elif isinstance(v, str):
            parts.append("%s='%s'" % (k, v))
        else:
            parts.append('%s=%s' % (k, v))
    return '^ask::%s(%s)' % (cls, ', '.join(parts))


def text(expr, t):
    """A Pure expression of JSON text for the one value expr of type t."""
    if t == 's':
        return "('\"' + %s + '\"')" % expr
    if t == 'i':
        return '%s->toString()' % expr
    if t == 'e':
        return "('\"' + %s->id() + '\"')" % expr
    if t == 's?':
        return "if(%s->isEmpty(), |'null', |'\"' + %s->toOne() + '\"')" % (expr, expr)
    raise ValueError(t)


def obj(var, o):
    parts = ["'\"%s\":' + %s" % (n, text('$%s.%s' % (var, n), t)) for n, t in o['sub']]
    if 'deep' in o:
        d, dn, many = o['deep']
        if many:
            parts.append("'\"%s\":' + $%s.%s->map(y|'{\"%s\":\"' + $y.%s + '\"}')->joinStrings('[', ',', ']')" % (d, var, d, dn, dn))
        else:
            parts.append("'\"%s\":' + if($%s.%s->isEmpty(), |'null', |'{\"%s\":\"' + $%s.%s->toOne().%s + '\"}')"
                         % (d, var, d, dn, var, d, dn))
    return "'{' + " + " + ',' + ".join(parts) + " + '}'"


def shown(kind, o):
    """A Pure expression of the JSON text of $t."""
    if kind == 'value':
        p = text('$t.p', o['t'])
    elif kind == 'maybe':
        p = text('$t.p', o['t'] + '?')
    elif kind == 'values':
        p = "$t.p->map(v|%s)->joinStrings('[', ',', ']')" % text('$v', o['t'])
    elif kind == 'object':
        p = "if($t.p->isEmpty(), |'null', |$t.p->toOne()->map(x|%s))" % obj('x', o)
    else:
        p = "$t.p->map(x|%s)->joinStrings('[', ',', ']')" % obj('x', o)
    return "'{\"k\":' + $t.k->toString() + ',\"p\":' + %s + '}'" % p


EXEC = 'execute(|%s, ask::M, ask::rt(), meta::pure::extension::defaultExtensions()).values'


def pure():
    os.makedirs(HERE + 'pure', exist_ok=True)
    for f in os.listdir(HERE + 'pure'):
        os.remove(HERE + 'pure/' + f)
    people = ',\n  '.join(inst('S', p, dict(firm='SF', orders='SO', maker='SM', parts='SP')) for p in PEOPLE)
    for name, _, kind, cls, sets, o in ROWS:
        body = '###Pure\n' + IMPORTS + SRC + cls + '\n' + (o.get('fn', '') + '\n' if 'fn' in o else '')
        body += '\n###Mapping\nMapping ask::M ( %s )\n\n###Pure\n' % o.get('flat', sets) + IMPORTS
        body += 'function ask::people(): ask::S[*] { [\n  %s ] }\n' % people
        body += ('function ask::rt(): Runtime[1] { ^Runtime(connectionStores=[^ConnectionStore(element=^ModelStore(), '
                 'connection=^ModelConnection(instances=newMap([pair(ask::S, list(ask::people()))])))]) }\n')
        body += ("function ask::rows(t: meta::pure::tds::TabularDataSet[1]): String[*] { $t.rows->map(r|$r.values->map(v|"
                 "if($v->instanceOf(meta::pure::tds::TDSNull), |'null', |$v->toString()))->joinStrings('[', ', ', ']')) }\n")
        for q, _, how, query in ways(kind, o):
            if how == 'objects':
                body += 'function ask::q_%s_%s(): String[*] { %s->map(t|%s) }\n' % (name, q, EXEC % query, shown(kind, o))
            elif how == 'keys':
                body += 'function ask::q_%s_%s(): String[*] { %s->map(t|$t.k->toString()) }\n' % (name, q, EXEC % query)
            elif how == 'pairs':
                a, b = o['sub'][0], o['sub'][1]
                cell = lambda n, t: ("if($x.%s->isEmpty(), |'null', |$x.%s->toOne()->toString())" % (n, n))
                body += ("function ask::q_%s_%s(): String[*] { %s->map(t|if($t.p->isEmpty(), |'[' + $t.k->toString() + ', null, null]', "
                         "|$t.p->map(x|'[' + $t.k->toString() + ', ' + %s + ', ' + %s + ']'))) }\n"
                         % (name, q, EXEC % query, cell(*a), cell(*b)))
            elif how == 'deeprows':
                d, dn, many = o['deep']
                k = "'[' + $t.k->toString() + ', "
                each = ("if($x.%s->isEmpty(), |%snull]', |$x.%s->map(y|%s' + $y.%s + ']'))" % (d, k, d, k, dn))
                body += ("function ask::q_%s_%s(): String[*] { %s->map(t|if($t.p->isEmpty(), |%snull]', |$t.p->map(x|%s))) }\n"
                         % (name, q, EXEC % query, k, each))
            elif how == 'rows':
                body += 'function ask::q_%s_%s(): String[*] { ask::rows(%s->toOne()) }\n' % (name, q, EXEC % query)
        open(HERE + 'pure/' + name + '.pure', 'w').write(body)


# ---- legend-engine: eng/j.pure -------------------------------------------------------------------------------------
def packed(s, pk):
    return re.sub(r'(?<![\w:])ask::', pk + '::ask::', s)


def engine():
    os.makedirs(HERE + 'eng', exist_ok=True)
    pure_, mp, rt, svc, args = [], [], [], [], []
    for name, _, kind, cls, sets, o in ROWS:
        if o.get('made'):
            continue
        for q, query, how, _ in ways(kind, o):
            if q not in ('fetch', 'checked', 'first2'):
                continue
            pk = (name + q).lower()
            pure_.append(packed(SRC + cls + '\n' + (o['fn'] + '\n' if 'fn' in o else ''), pk))
            chain = 'Mapping ask::M1 ( %s )\n' % o['chain'] if 'chain' in o else ''
            mp.append(packed(chain + 'Mapping ask::M ( %s )\n' % sets, pk))
            rt.append(packed("Runtime ask::R { mappings: [ ask::M ]; connections: [ ModelStore: [ j: #{ JsonModelConnection "
                             "{ class: ask::S; url: 'data:application/json,%s'; } }#%s ] ]; }\n"
                             % (json.dumps(PEOPLE, separators=(',', ':')),
                                ', mc: #{ ModelChainConnection { mappings: [ ask::M1 ]; } }#' if 'chain' in o else ''), pk))
            svc.append(packed('''Service demo::S_%s
{
  pattern: '/demo/%s';
  documentation: 'x';
  execution: Single { query: |%s; mapping: ask::M; runtime: ask::R; }
  testSuites: [ s_%s: { tests: [ t: { serializationFormat: PURE; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[]'; }#; }# ] } ] } ]
}
''' % (pk, pk, query, pk), pk))
            args.append('--testable=demo::S_' + pk)
    open(HERE + 'eng/j.pure', 'w').write('###Pure\n' + ''.join(pure_) + '###Mapping\n' + ''.join(mp)
                                         + '###Runtime\n' + ''.join(rt) + '###Service\n' + ''.join(svc))
    open(HERE + 'eng/args', 'w').write(' '.join(args))
    return len(args)


if __name__ == '__main__':
    lite(); lite(DIRTY, 'grid.dirty.q'); mixed(); pure(); n = engine()
    cells = [dict(row=name, what=what, kind=kind, way=q, how=how, made=bool(o.get('made')), like=o.get('like'),
                  star=bool(o.get('star')))
             for name, what, kind, _, _, o in ROWS for q, _, how, _ in ways(kind, o)]
    json.dump(dict(rows=[dict(name=r[0], what=r[1], kind=r[2], line=r[4]) for r in ROWS], cells=cells),
              open(HERE + 'cells.json', 'w'), indent=1)
    print(len(ROWS), 'rows,', len(cells), 'cells,', 2 * len(cells), "questions of lite's,", n, "of legend-engine's")
