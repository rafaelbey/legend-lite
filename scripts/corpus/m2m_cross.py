"""
Model-to-model, crossed: 8120-m2m-cross.pure (the model) and 99-m2m-cross-services.pure (its services).

m2m.py writes one service a feature. A class mapped in Pure fails where features meet: a value computed over a link that
reaches nothing, read through two mappings, sorted. So this crosses

  how      a target property is written: a column as it is, arithmetic, a function, a map over an optional value, a
           conditional, an enumeration mapping, a comparison, the source's own derived property, a function of the
           source object, a value one link away, a reduction of a to-many end, a constant, a date's part
  use      what the query does with it: project, compare, sort and cut, group, sum, dedupe, compute over, fetch
  shape    the target's set: plain, a ~filter on a column or through a link, a union of two sets, a second set that a
           property names, an included mapping
  place    where the target object stands: at the root, on an object made of the same source object, one link away, or
           in a to-many
  layers   the target mapped from the source, or from another class mapped from it

and picks services that cover every pair of values two of these take (`cells`), so each lands in many contexts.

The expected rows are computed here from the seeded rows (`expected`): the source's columns through the calculator's own
readers (oracle.py), the property's value by the same expression over them, then the use. Never from an engine.
"""
from __future__ import annotations

from collections import Counter
from dataclasses import dataclass
from itertools import combinations, product

from query import Proj, Spec

SOURCE_MAPPING, SOURCE_CHAIN = "m2m::SourceMapping", "m2m::SourceChain"
DEAL, SLICE, DESK = "m2m::src::Deal", "m2m::src::Slice", "m2m::src::BookRecord"


@dataclass(frozen=True)
class How:
    """One property of the target: how the first layer writes it over the source object `{s}`, how the second writes it
    over the first's `{p}`, and the same two values over the source's columns, which `reads` names."""
    name: str
    type: str
    optional: bool
    pure: str
    reads: tuple            # (alias, path, reduction or None, the property it reduces or None)
    value: str              # `$x.<alias>`
    again: str
    twice: str
    kind: str
    transformer: str = ""


def _col(*paths):
    return tuple((p.split(".")[-1], tuple(p.split(".")), None, None) for p in paths)


HOWS = [
    How("status", "String", False, "{s}.status", _col("status"), "$x.status", "{p} + '!'", "$x.status + '!'", "string"),
    How("qty", "Float", False, "{s}.qty", _col("qty"), "$x.qty", "{p} * 2.0", "$x.qty * 2.0", "float"),
    How("gross", "Float", False, "{s}.qty * {s}.px", _col("qty", "px"), "$x.qty * $x.px", "{p} + 1.0",
        "$x.qty * $x.px + 1.0", "float"),
    How("ref", "String", False, "{s}.dealId + ':' + {s}.currency", _col("dealId", "currency"),
        "$x.dealId + ':' + $x.currency", "{p}->toLower()", "toLower($x.dealId + ':' + $x.currency)", "string"),
    How("typeLower", "String", False, "{s}.tradeType->toLower()", _col("tradeType"), "toLower($x.tradeType)",
        "{p} + '!'", "toLower($x.tradeType) + '!'", "string"),
    How("feesDoubled", "Float", True, "{s}.fees->map(f | $f * 2.0)", _col("fees"), "$x.fees * 2.0",
        "{p}->map(v | $v + 1.0)", "$x.fees * 2.0 + 1.0", "float"),
    How("band", "String", False, "if({s}.notional > 1000000.0, |'large', |'small')", _col("notional"),
        "if($x.notional > 1000000.0, |'large', |'small')", "{p} + '!'",
        "if($x.notional > 1000000.0, |'large!', |'small!')", "string"),
    How("role", "mx::Role", False, "{s}.tradeType", _col("tradeType"),
        "if($x.tradeType == 'AGENCY', |'AGENT', |'DEALER')", "{p}",
        "if($x.tradeType == 'AGENCY', |'AGENT', |'DEALER')", "string", transformer="EnumerationMapping {shape}Roles: "),
    How("large", "Boolean", False, "{s}.notional > 1000000.0", _col("notional"), "$x.notional > 1000000.0", "!{p}",
        "$x.notional <= 1000000.0", "bool"),
    How("tripled", "Float", False, "{s}.scaled(3.0)", _col("notional"), "$x.notional * 3.0", "{p} + 1.0",
        "$x.notional * 3.0 + 1.0", "float"),
    How("tag", "String", False, "mx::tagOf({s})", _col("tradeType", "status"), "$x.tradeType + '/' + $x.status",
        "{p}->toLower()", "toLower($x.tradeType + '/' + $x.status)", "string"),
    How("deskName", "String", True, "{s}.desk.name", _col("desk.name"), "$x.name", "{p}->map(v | $v + '!')",
        "$x.name + '!'", "string"),
    How("partyName", "String", True, "{s}.party.legalName", _col("party.legalName"), "$x.legalName",
        "{p}->map(v | $v->toUpper())", "toUpper($x.legalName)", "string"),
    How("slices", "Integer", False, "{s}.slices->size()", (("n", ("slices",), "count", None),), "$x.n", "{p} + 1",
        "$x.n + 1", "int"),
    How("sliced", "Float", False, "{s}.slices.qty->sum()", (("t", ("slices",), "sum", "qty"),), "$x.t", "{p} + 1.0",
        "$x.t + 1.0", "float"),
    How("kind", "String", False, "'deal'", (), "'deal'", "{p} + '!'", "'deal!'", "string"),
    How("dayOf", "Integer", False, "{s}.tradeDate->dayOfMonth()", _col("tradeDate"), "dayOfMonth($x.tradeDate)",
        "{p} + 1", "dayOfMonth($x.tradeDate) + 1", "int"),
]
BY_NAME = {h.name: h for h in HOWS}

USES = ["project", "equals", "differs", "above", "holds", "absent", "top", "groups", "total", "distinct", "compute",
        "tree", "treeKept", "exists", "counted"]
SHAPES = ["Plain", "Kept", "KeptByDesk", "Union", "Routed", "Included"]
PLACES = ["root", "same", "link", "many"]
LAYERS = [1, 2]

# The set's ~filter over the source object: the Pure, and the same over its columns. Routed's is its second set's, which
# the holders' properties name; a query of the class itself reads the first.
FILTERS = {"Kept": ("{s}.status == 'EXECUTED'", (), "$x.status == 'EXECUTED'"),
           "KeptByDesk": ("{s}.desk.currency == 'USD'", (("deskCurrency", ("desk", "currency"), None, None),),
                          "$x.deskCurrency == 'USD'"),
           "Routed": ("{s}.tradeType == 'AGENCY'", _col("tradeType"), "$x.tradeType == 'AGENCY'")}


@dataclass(frozen=True)
class Cell:
    how: str
    use: str
    shape: str
    place: str
    layers: int

    @property
    def name(self) -> str:
        def cap(s):
            return s[0].upper() + s[1:]
        return f"MXC_{cap(self.how)}_{cap(self.use)}_{self.shape}_{cap(self.place)}{self.layers}"


def valid(cell: Cell) -> bool:
    h = BY_NAME[cell.how]
    number = h.type in ("Float", "Integer")
    optional = h.optional or cell.place == "link" or cell.place == "same" and cell.shape in FILTERS
    many = cell.place == "many"
    if cell.use in ("exists", "counted") and not many or many and cell.use not in ("exists", "counted", "project",
                                                                                 "tree"):
        return False
    if cell.use in ("equals", "differs", "treeKept", "exists", "counted") and h.type == "Boolean":
        return False
    if cell.use in ("above", "total") and not number:
        return False
    if cell.use == "holds" and h.type != "Boolean":
        return False
    # No seeded deal lacks its desk, so nothing would answer `desk.name` absent at the root
    if cell.use == "absent" and (not optional or cell.how == "deskName" and cell.place in ("root", "same")
                                 and cell.shape not in FILTERS):
        return False
    # A sort over an absent value is the database's to place: the calculator refuses it
    if cell.use == "top" and (optional or h.type in ("Boolean", "mx::Role") or cell.how in ("kind",)):
        return False
    if cell.use == "compute" and h.type == "mx::Role":
        return False
    return True


def cells() -> list[Cell]:
    """Cells that cover every pair of values two axes can take together, picked greedily: each time the cell that covers
    the most pairs still open, and of equals the one whose values are the least used yet."""
    axes = ("how", "use", "shape", "place", "layers")
    every = [c for c in (Cell(h.name, u, s, p, n) for h, u, s, p, n in product(HOWS, USES, SHAPES, PLACES, LAYERS))
             if valid(c)]
    values = {c: [(a, getattr(c, a)) for a in axes] for c in every}
    covers = {c: frozenset(combinations(v, 2)) for c, v in values.items()}
    open_ = set().union(*covers.values())
    used = Counter()
    out = []
    while open_:
        best = max(every, key=lambda c: (len(covers[c] & open_), -sum(used[v] for v in values[c])))
        out.append(best)
        open_ -= covers[best]
        used.update(values[best])
    return out


# ---------------------------------------------------------------- the model

def _properties(layer: int) -> list[str]:
    return [f"    {h.name}: {h.type}[{'0..1' if h.optional else '1'}];" for h in HOWS]


def _package(layer: int) -> str:
    return "mx" if layer == 1 else "mx::two"


def _lines(layer: int, hows, shape: str = "") -> list[str]:
    out = []
    for h in hows:
        if layer == 1:
            out.append(f"{h.name}: {h.transformer.format(shape=shape)}{h.pure.format(s='$src')}")
        else:
            out.append(f"{h.name}: {h.again.format(p='$src.' + h.name)}")
    return out


def _set(head: str, src: str, lines, keep: str | None = None) -> str:
    body = [f"~src {src}"] + ([f"~filter {keep}"] if keep else [])
    return (f"    {head}: Pure\n    {{\n" + "".join(f"        {b}\n" for b in body)
            + ",\n".join(f"        {x}" for x in lines) + "\n    }")


def _holders(layer: int, view: str = "view", views: str = "views") -> list[str]:
    """The classes a target object stands on, mapped beside it, each by a property written `view` or `views`."""
    p = _package(layer)
    sources = ((DEAL, "$src"), (SLICE, "$src.deal"), (DESK, "$src.deskDeals")) if layer == 1 else (
        ("mx::Ticket", "$src.view"), ("mx::Slip", "$src.view"), ("mx::DeskView", "$src.views"))
    return [_set(f"{p}::Ticket", sources[0][0], ["dealId: $src.dealId", f"{view}: {sources[0][1]}"]),
            _set(f"{p}::Slip", sources[1][0], ["sliceId: $src.sliceId", f"{view}: {sources[1][1]}"]),
            _set(f"{p}::DeskView", sources[2][0], ["bookId: $src.bookId", f"{views}: {sources[2][1]}"])]


def _mapping(shape: str) -> str:
    key = ["dealId: $src.dealId"]
    if shape == "Included":
        return "Mapping mx::Included\n(\n    include mx::Plain\n)"
    sets = []
    lines, holders = key + _lines(1, HOWS, shape), _holders(1)
    if shape == "Routed":
        sets += [_set("*mx::View", DEAL, lines),
                 _set("mx::View[agency]", DEAL, lines, FILTERS[shape][0].format(s="$src"))]
        holders = _holders(1, "view[agency]", "views[agency]")
    elif shape in FILTERS:
        sets.append(_set("mx::View", DEAL, lines, FILTERS[shape][0].format(s="$src")))
    elif shape == "Union":
        sets.append("    *mx::View: Operation\n    {\n        meta::pure::router::operations::"
                    "union_OperationSetImplementation_1__SetImplementation_MANY_(agency, principal)\n    }")
        sets += [_set(f"mx::View[{n.lower()}]", DEAL, lines, f"$src.tradeType == '{n}'")
                 for n in ("AGENCY", "PRINCIPAL")]
    else:
        sets.append(_set("mx::View", DEAL, lines))
    codes = (f"    mx::Role: EnumerationMapping {shape}Roles\n    {{\n        AGENT: ['AGENCY'],\n"
             "        DEALER: ['PRINCIPAL']\n    }")
    return f"Mapping mx::{shape}\n(\n" + "\n\n".join([codes] + sets + holders) + "\n)"


def build_source() -> str:
    out = ["// GENERATED by scripts/corpus/m2m_cross.py -- do not edit by hand.",
           "//",
           "// One class mapped in Pure from m2m::src::Deal in every way a property is written (scripts/corpus/m2m_cross.py),",
           "// in six mappings that differ in the set's shape, held by classes that reach it by the same source object, by a",
           "// link and by a to-many; and a second layer (mx::two) mapped in Pure from the first.",
           "###Pure",
           "Enum mx::Role\n{\n    AGENT,\n    DEALER\n}",
           "",
           f"function mx::tagOf(d: {DEAL}[1]): String[1]\n{{\n    $d.tradeType + '/' + $d.status\n}}"]
    for layer in LAYERS:
        p = _package(layer)
        out += ["", f"Class {p}::View\n{{\n    dealId: String[1];\n" + "\n".join(_properties(layer)) + "\n}",
                "", f"Class {p}::Ticket\n{{\n    dealId: String[1];\n    view: {p}::View[0..1];\n}}",
                "", f"Class {p}::Slip\n{{\n    sliceId: String[1];\n    view: {p}::View[0..1];\n}}",
                "", f"Class {p}::DeskView\n{{\n    bookId: String[1];\n    views: {p}::View[*];\n}}"]
    out += ["", "###Mapping", "\n\n".join(_mapping(s) for s in SHAPES), "",
            "Mapping mx::two::Second\n(\n" + "\n\n".join(
                [_set("mx::two::View", "mx::View", ["dealId: $src.dealId"] + _lines(2, HOWS))] + _holders(2)) + "\n)",
            "", "###Connection"]
    out += [f"ModelChainConnection mx::two::{s}Chain\n{{\n    mappings: [\n        mx::{s},\n        {SOURCE_MAPPING}\n    ];\n}}"
            for s in SHAPES]
    out += ["", "###Runtime"]
    for s in SHAPES:
        for layer in LAYERS:
            mapping = f"mx::{s}" if layer == 1 else "mx::two::Second"
            chain = SOURCE_CHAIN if layer == 1 else f"mx::two::{s}Chain"
            out.append(f"Runtime {_package(layer)}::{s}RT\n{{\n    mappings:\n    [\n        {mapping}\n    ];\n"
                       f"    connections:\n    [\n        ModelStore: [ chain: {chain} ],\n"
                       f"        store::DB: [ environment: store::Conn ]\n    ];\n}}")
    return "\n".join(out) + "\n"


# ---------------------------------------------------------------- the calculator

KEYS = {"root": "dealId", "same": "dealId", "link": "sliceId", "many": "bookId"}


def _read(c, tables, root: str, reads) -> list[dict]:
    import oracle

    spec = Spec("stress::_MXC", "", "", root)
    spec.projections = [Proj(a, [*path], agg=agg, over=over) for a, path, agg, over in dict.fromkeys(reads)]
    return oracle.evaluate(c, spec, tables)


def _views(c, tables, cell: Cell) -> list[tuple]:
    """Each row the query's root has, as (its key, the target objects it reaches), an object being {dealId, v, k}: its
    key, the property's value, and the status a total is grouped by."""
    import oracle

    h = BY_NAME[cell.how]
    kept = None if cell.shape == "Routed" and cell.place == "root" else FILTERS.get(cell.shape)
    _text, reads, keep = kept or ("", (), None)
    deals = _read(c, tables, DEAL, (*_col("dealId", "status"), ("desk", ("desk", "bookId"), None, None), *h.reads, *reads))
    view = {r["dealId"]: {"dealId": r["dealId"],
                          "v": oracle.render(oracle._relation_expression(r, h.value if cell.layers == 1 else h.twice),
                                             h.kind),
                          "k": r["status"] + ("!" if cell.layers == 2 else "")}
            for r in deals if keep is None or oracle._relation_expression(r, keep) is True}
    if cell.place == "root":
        return [(k, [v]) for k, v in view.items()]
    if cell.place == "same":
        return [(r["dealId"], [view[r["dealId"]]] if r["dealId"] in view else []) for r in deals]
    if cell.place == "link":
        return [(r["sliceId"], [view[r["d"]]] if r["d"] in view else [])
                for r in _read(c, tables, SLICE, (*_col("sliceId"), ("d", ("deal", "dealId"), None, None)))]
    return [(b["bookId"], [view[r["dealId"]] for r in deals if r["desk"] == b["bookId"] and r["dealId"] in view])
            for b in _read(c, tables, DESK, _col("bookId"))]


def _literal(cell: Cell, views: list[tuple]):
    """The value a comparison is with: one the property takes, held by nearest a third of the objects. `!=` with the
    one value every object holds would answer the absent alone, so it is with a value none holds."""
    values = [v["v"] for _k, vs in views for v in vs if v["v"] is not None]
    if cell.use == "differs" and len(set(values)) == 1:
        return values[0] + ("?" if isinstance(values[0], str) else 1)
    whole = [x for x in values if not isinstance(x, float) or x == int(x)] or values
    return min(sorted(set(whole)), key=lambda x: abs(values.count(x) * 3 - len(values)))


def _threshold(views: list[tuple]):
    values = sorted(v["v"] for _k, vs in views for v in vs if v["v"] is not None)
    return values[len(values) // 2] if values[0] != values[len(values) // 2] else values[-1] - 1


def _text(value, h: How) -> str:
    if h.type == "mx::Role":
        return f"mx::Role.{value}"
    return "'" + value + "'" if isinstance(value, str) else repr(value)


def answer(c, tables, cell: Cell) -> tuple[str, list[dict], bool]:
    """The service's query, its expected rows, and whether it is a graph fetch."""
    h = BY_NAME[cell.how]
    views = _views(c, tables, cell)
    p = _package(cell.layers)
    key = KEYS[cell.place]
    root = f"{p}::" + {"root": "View", "same": "Ticket", "link": "Slip", "many": "DeskView"}[cell.place]
    path = f"$x.{h.name}" if cell.place == "root" else f"$x.view.{h.name}" if cell.place != "many" else f"$x.views.{h.name}"
    flat = [(k, vs[0]["v"] if vs else None, vs[0]["k"] if vs else None) for k, vs in views]
    optional = h.optional or cell.place != "root"
    lit = threshold = None
    if cell.use in ("equals", "differs", "treeKept", "exists", "counted"):
        lit = _literal(cell, views)
    if cell.use == "above":
        threshold = _threshold(views)
    head = f"{root}.all()"
    two = f"->project([x|$x.{key}, x|{path}], ['id', 'v'])"
    if cell.place == "many":
        if cell.use == "project":
            return head + two, [{"id": k, "v": v["v"]} for k, vs in views for v in vs] + [
                {"id": k, "v": None} for k, vs in views if not vs], False
        if cell.use == "tree":
            return (f"{head}->graphFetch(#{{{root}{{{key}, views{{dealId, {h.name}}}}}}}#)"
                    f"->serialize(#{{{root}{{{key}, views{{dealId, {h.name}}}}}}}#)",
                    [{key: k, "views": [{"dealId": v["dealId"], h.name: v["v"]} for v in vs]} for k, vs in views], True)
        test = f"w|$w.{h.name} == {_text(lit, h)}"
        if cell.use == "exists":
            return (f"{head}->filter(x|$x.views->exists({test}))->project([x|$x.{key}], ['id'])",
                    [{"id": k} for k, vs in views if any(v["v"] == lit for v in vs)], False)
        return (f"{head}->project([x|$x.{key}, x|$x.views->filter({test})->size()], ['id', 'n'])",
                [{"id": k, "n": sum(v["v"] == lit for v in vs)} for k, vs in views], False)
    if cell.use == "project":
        return head + two, [{"id": k, "v": v} for k, v, _s in flat], False
    if cell.use == "equals":
        return f"{head}->filter(x|{path} == {_text(lit, h)}){two}", [{"id": k, "v": v} for k, v, _s in flat if v == lit], False
    if cell.use == "differs":
        return f"{head}->filter(x|{path} != {_text(lit, h)}){two}", [{"id": k, "v": v} for k, v, _s in flat if v != lit], False
    if cell.use == "above":
        return (f"{head}->filter(x|{path} > {threshold!r}){two}",
                [{"id": k, "v": v} for k, v, _s in flat if v is not None and v > threshold], False)
    if cell.use == "holds":
        test = path if cell.place == "root" else f"{path} == true"
        return f"{head}->filter(x|{test})->project([x|$x.{key}], ['id'])", [{"id": k} for k, v, _s in flat if v], False
    if cell.use == "absent":
        return (f"{head}->filter(x|{path}->isEmpty())->project([x|$x.{key}], ['id'])",
                [{"id": k} for k, v, _s in flat if v is None], False)
    if cell.use == "top":
        rows = sorted(sorted(flat, key=lambda r: r[0]), key=lambda r: r[1], reverse=True)[:5]
        return f"{head}{two}->sort([desc('v'), asc('id')])->take(5)", [{"id": k, "v": v} for k, v, _s in rows], False
    if cell.use == "groups":
        values = list(dict.fromkeys(v for _k, v, _s in flat))
        return (f"{head}->groupBy([x|{path}], [agg(x|$x.{key}, y|$y->count())], ['v', 'n'])",
                [{"v": v, "n": sum(w == v for _k, w, _s in flat)} for v in values], False)
    if cell.use == "total":
        import oracle
        status = path.rsplit(".", 1)[0] + ".status"
        keys = list(dict.fromkeys(s for _k, _v, s in flat))
        rows = []
        for s in keys:
            values = [v for _k, v, t in flat if t == s and v is not None]
            rows.append({"k": s, "t": oracle._exact_sum(values) if values else None})
        return f"{head}->groupBy([x|{status}], [agg(x|{path}, y|$y->sum())], ['k', 't'])", rows, False
    if cell.use == "distinct":
        return (f"{head}->project([x|{path}], ['v'])->distinct()",
                [{"v": v} for v in dict.fromkeys(v for _k, v, _s in flat)], False)
    if cell.use == "compute":
        on = {"String": ("{v} + '?'", lambda v: v + "?"), "Float": ("{v} * 2.0", lambda v: v * 2.0),
              "Integer": ("{v} * 2", lambda v: v * 2), "Boolean": ("if({v}, |'yes', |'no')", lambda v: "yes" if v else "no")}
        text, fn = on[h.type]
        text = f"{path}->map(v|{text.format(v='$v')})" if optional else text.format(v=path)
        return (f"{head}->project([x|$x.{key}, x|{text}], ['id', 'v'])",
                [{"id": k, "v": None if v is None else fn(v)} for k, v, _s in flat], False)
    nested = cell.place != "root"
    body = f"{key}, view{{{h.name}}}" if nested else f"{key}, {h.name}"
    rows = [(k, v, vs) for (k, v, _s), (_k, vs) in zip(flat, views)]
    keep = ""
    if cell.use == "treeKept":
        # legend-engine writes a fetched graph of one row as the object, not a list of one (F29)
        same = sum(v == lit for _k, v, _vs in rows) > 1
        keep = f"->filter(x|{path} {'==' if same else '!='} {_text(lit, h)})"
        rows = [r for r in rows if (r[1] == lit) is same]
    return (f"{head}{keep}->graphFetch(#{{{root}{{{body}}}}}#)->serialize(#{{{root}{{{body}}}}}#)",
            [{key: k, "view": {h.name: v} if vs else None} if nested else {key: k, h.name: v} for k, v, vs in rows], True)


def specs(c, tables) -> list[tuple[Spec, list[dict]]]:
    """Each cell as (its service, its expected rows)."""
    out = []
    for n, cell in enumerate(cells(), 1):
        text, rows, graph = answer(c, tables, cell)
        p = _package(cell.layers)
        s = Spec(f"stress::{cell.name}", f"/stress/m2m/cross/{n:03d}",
                 f"{cell.how} used in {cell.use}: set {cell.shape}, {cell.place}, {cell.layers} layer(s) of Pure mapping.",
                 f"{p}::View")
        s.text = text
        s.graph = {} if graph else None
        s.mapping = f"mx::{cell.shape}" if cell.layers == 1 else "mx::two::Second"
        s.runtime = f"{p}::{cell.shape}RT"
        s.connection = "environment"
        out.append((s, rows))
    return out
