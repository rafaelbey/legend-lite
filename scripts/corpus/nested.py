"""
Model-to-model over a JSON record with objects inside it: the services of 99-nested-services.pure
(docs/designs/2026-12-23-parity-program.md, part 4).

Each SHAPE is what one mapping reads of the nested objects, asked for as a graph by four ROUTES: the mapping over a
service's test data, over the JSON its connection holds, over a second mapping that copies the objects, and beneath one.
Each is a projection too, which legend-engine refuses over a JSON connection (F178): its rows are what legend-engine
answers of the same projection over a relational source, a row for each value and one where there is none. The expected
answers are computed here, from RECORDS and each line's own Python; no engine is asked and the Pure is never read.
"""
from __future__ import annotations

import json
from dataclasses import dataclass, field, replace
from typing import Callable

# One kind of absence each: a record without the object, one that says null, an empty list, a record without the list,
# a null inside. And what is there twice: a record (id 7), and an object in a list (id 8).
_TWICE = {"id": 7, "main": {"name": "T", "code": "t1", "city": "Oslo", "staff": [{"who": "Ivy", "age": 29}]},
          "firms": [{"name": "F", "code": "f3", "city": "Rome", "staff": [{"who": "Jo", "age": 44}]}]}
_PAIR = {"name": "P", "code": "p1", "city": "Bonn", "staff": [{"who": "Kay", "age": 36}]}
RECORDS: list[dict] = [
    {"id": 1, "main": {"name": "M", "code": "m1", "city": "Oslo", "staff": [{"who": "Ann", "age": 41}, {"who": "Bo", "age": 25}]},
     "firms": [{"name": "F", "code": "f1", "city": "Rome", "staff": [{"who": "Cy", "age": 52}, {"who": "Di", "age": 30}]},
               {"name": "G", "code": "g1", "city": "Oslo", "staff": []},
               {"name": "H", "code": "h1", "city": "Rome", "staff": [{"who": "Ed", "age": 38}]}]},
    {"id": 2, "main": {"name": "G", "code": "g2", "city": "Bonn", "staff": []}, "firms": []},
    {"id": 3, "firms": [{"name": "H", "code": "h2", "city": "Rome", "staff": [{"who": None, "age": 61}]}]},
    {"id": 4, "main": None, "firms": [{"name": "F", "code": "f2", "city": "Bonn", "staff": [{"who": "Flo", "age": None}]}]},
    {"id": 5, "main": {"name": None, "code": "n1", "city": "Rome", "staff": [{"who": "Gus", "age": 33}]},
     "firms": [{"code": "n2", "city": "Oslo", "staff": []}]},
    {"id": 6, "main": {"name": "K", "code": "k1", "city": "Bonn", "staff": [{"who": "Hal", "age": 47}]}},
    _TWICE, _TWICE,
    {"id": 8, "firms": [_PAIR, _PAIR]},
]

SRC, MID, TO = "nested::src", "nested::mid", "nested::to"
PROPERTIES = {
    "Group": "id: Integer[1]; main: {p}::Firm[0..1]; firms: {p}::Firm[*]; one: String[0..1]; many: String[*]; size: Integer[0..1];",
    "Firm": "name: String[0..1]; code: String[0..1]; city: String[0..1]; label: String[0..1]; size: Integer[0..1]; "
            "staff: {p}::Person[*];",
    "Person": "who: String[0..1]; age: Integer[0..1];",
}
SOURCE = {
    "Group": "id: Integer[1]; main: {p}::Firm[0..1]; firms: {p}::Firm[*];",
    "Firm": "name: String[0..1]; code: String[1]; city: String[1]; staff: {p}::Person[*];",
    "Person": "who: String[0..1]; age: Integer[0..1];",
}
# the class between two mappings: a target whose code and city are there, as the source's are
BETWEEN = {**PROPERTIES, "Firm": PROPERTIES["Firm"].replace("code: String[0..1]; city: String[0..1]", "code: String[1]; city: String[1]")}
CHILD = {"main": "Firm", "firms": "Firm", "staff": "Person"}
MANY = {"firms", "staff", "many"}


def many(o: dict, prop: str) -> list:
    return o.get(prop) or []


def names(o: dict, prop: str) -> list:
    return [f["name"] for f in many(o, prop) if f.get("name") is not None]


def main(o: dict) -> dict:
    return o.get("main") or {}


@dataclass(frozen=True)
class Line:
    """A property's line: its Pure over $src, and the same of a record's object."""
    pure: str
    value: Callable[[dict], object]


def copy(prop: str) -> Line:
    return Line(f"$src.{prop}", lambda o: many(o, prop) if prop in MANY else o.get(prop))


@dataclass(frozen=True)
class Shape:
    """A mapping's lines and ~filters by class, what a query asks for (a tree of properties), and the one path of it a
    projection reads."""
    name: str
    tree: dict
    path: str
    lines: dict[str, dict[str, Line]] = field(default_factory=dict)
    filters: dict[str, Line] = field(default_factory=dict)
    # a filter of the query itself
    where: Line | None = None
    # the lines of a second mapping over this one, each read of the object this one makes; and the routes it is for
    above: dict[str, dict[str, Line]] = field(default_factory=dict)
    routes: tuple[str, ...] = ("direct", "held", "over", "under")

    def line(self, cls: str, prop: str) -> Line:
        return self.lines.get(cls, {}).get(prop) or copy(prop)

    def reads(self) -> dict[str, list[str]]:
        """The properties each class's set maps: what is asked for."""
        out: dict[str, list[str]] = {}

        def walk(cls: str, tree: dict) -> None:
            have = out.setdefault(cls, [])
            for prop, below in tree.items():
                if prop not in have:
                    have.append(prop)
                if below:
                    walk(CHILD[prop], below)
        walk("Group", {"id": None, **self.tree})
        if self.where and "main" not in out["Group"]:
            walk("Group", {"main": {"name": None}})
        return out


NAME = {"name": None}
STAFFED = {"name": None, "staff": {"who": None}}
NOT_G = Line("$src.firms->filter(f | $f.name != 'G')", lambda o: [f for f in many(o, "firms") if f.get("name") != "G"])
SHAPES = [
    Shape("One", {"main": NAME}, "main.name"),
    Shape("One_Deep", {"main": STAFFED}, "main.staff.who"),
    Shape("Many", {"firms": NAME}, "firms.name"),
    Shape("Many_Deep", {"firms": {"name": None, "staff": {"who": None, "age": None}}}, "firms.staff.who"),
    Shape("Both", {"main": NAME, "firms": {"code": None}}, "firms.code"),
    Shape("Computed", {"firms": {"label": None}}, "firms.label",
          {"Firm": {"label": Line("$src.code + '-' + $src.city", lambda f: f["code"] + "-" + f["city"])}}),
    Shape("Computed_One", {"main": {"label": None}}, "main.label",
          {"Firm": {"label": Line("$src.code + '-' + $src.city", lambda f: f["code"] + "-" + f["city"])}}),
    Shape("Computed_Absent", {"firms": {"label": None}}, "firms.label",
          {"Firm": {"label": Line("$src.name->map(n | $src.code + '-' + $n)",
                                  lambda f: None if f.get("name") is None else f["code"] + "-" + f["name"])}}),
    Shape("LineFilter", {"firms": NAME}, "firms.name", {"Group": {"firms": NOT_G}}),
    Shape("LineFilter_Deep", {"firms": STAFFED}, "firms.staff.who",
          {"Firm": {"staff": Line("$src.staff->filter(p | $p.age > 35)",
                                  lambda f: [p for p in many(f, "staff") if p["age"] is not None and p["age"] > 35])}}),
    Shape("ChildFilter", {"firms": NAME}, "firms.name",
          filters={"Firm": Line("$src.name == 'F'", lambda f: f.get("name") == "F")}),
    Shape("ChildFilter_One", {"main": NAME}, "main.name",
          filters={"Firm": Line("$src.name == 'M'", lambda f: f.get("name") == "M")}),
    Shape("ChildFilter_Deep", {"firms": STAFFED}, "firms.staff.who",
          filters={"Person": Line("$src.age > 35", lambda p: p["age"] is not None and p["age"] > 35)}),
    Shape("RootFilter", {"main": NAME}, "main.name",
          filters={"Group": Line("$src.main.city == 'Oslo' || $src.main.city == 'Rome'",
                                 lambda g: main(g).get("city") in ("Oslo", "Rome"))}),
    Shape("RootFilter_Many", {"firms": NAME}, "firms.name",
          filters={"Group": Line("$src.firms->exists(f | $f.name == 'F')", lambda g: "F" in names(g, "firms"))}),
    Shape("RootFilter_Empty", {"firms": NAME}, "firms.name",
          filters={"Group": Line("$src.main->isEmpty()", lambda g: not g.get("main"))}),
    Shape("Size", {"size": None}, "size", {"Group": {"size": Line("$src.firms->size()", lambda g: len(many(g, "firms")))}}),
    Shape("Size_Filtered", {"size": None}, "size", {"Group": {"size": Line(
        "$src.firms->filter(f | $f.name != 'G')->size()", lambda g: len(NOT_G.value(g)))}}),
    Shape("Size_Child", {"firms": {"code": None, "size": None}}, "firms.size",
          {"Firm": {"size": Line("$src.staff->size()", lambda f: len(many(f, "staff")))}}),
    Shape("Size_Deep", {"size": None}, "size", {"Group": {"size": Line(
        "$src.firms.staff->size()", lambda g: sum(len(many(f, "staff")) for f in many(g, "firms")))}}),
    Shape("Value", {"one": None}, "one", {"Group": {"one": Line("$src.main.name", lambda g: main(g).get("name"))}}),
    Shape("Value_Computed", {"one": None}, "one", {"Group": {"one": Line(
        "$src.main.name->map(n | $n + '!')", lambda g: main(g)["name"] + "!" if main(g).get("name") else None)}}),
    Shape("Values", {"many": None}, "many", {"Group": {"many": Line("$src.firms.name", lambda g: names(g, "firms"))}}),
    Shape("Values_Deep", {"many": None}, "many", {"Group": {"many": Line("$src.firms.staff.who", lambda g: [
        p["who"] for f in many(g, "firms") for p in many(f, "staff") if p["who"] is not None])}}),
    Shape("Values_Joined", {"one": None}, "one", {"Group": {"one": Line(
        "$src.firms.name->joinStrings(',')", lambda g: ",".join(names(g, "firms")))}}),
    Shape("Values_Main", {"many": None}, "many", {"Group": {"many": Line("$src.main.staff.who", lambda g: [
        p["who"] for p in many(main(g), "staff") if p["who"] is not None])}}),
    Shape("Values_Sorted", {"many": None}, "many", {"Group": {"many": Line(
        "$src.firms->sortBy(f | $f.code)->reverse().name",
        lambda g: [f["name"] for f in sorted(many(g, "firms"), key=lambda f: f["code"], reverse=True)
                   if f.get("name") is not None])}}),
    Shape("RootFilter_Deep", {"firms": NAME}, "firms.name",
          filters={"Group": Line("$src.firms.staff->exists(p | $p.age > 40)", lambda g: any(
              p["age"] is not None and p["age"] > 40 for f in many(g, "firms") for p in many(f, "staff")))}),
    Shape("Chain_Computed", {"firms": {"code": None, "label": None}}, "firms.label",
          {"Firm": {"label": Line("$src.code + '-' + $src.city", lambda f: f["code"] + "-" + f["city"])}},
          above={"Group": {"id": Line("$src.id + 10", lambda g: g["id"] + 10)},
                 "Firm": {"code": Line("$src.code + '?'", lambda f: f["code"] + "?")}}, routes=("under",)),
    Shape("First", {"main": NAME}, "main.name", {"Group": {"main": Line(
        "$src.firms->first()", lambda g: (many(g, "firms") or [None])[0])}}),
    Shape("Where", {"main": NAME}, "main.name",
          where=Line("$x.main.name == 'M' || $x.main.name == 'G'", lambda g: main(g).get("name") in ("M", "G"))),
    Shape("Where_Many", {"firms": NAME}, "firms.name",
          where=Line("$x.firms->exists(f | $f.name == 'F')", lambda g: "F" in names(g, "firms"))),
]

# how the mapping reaches the JSON: from the test's data; from its connection's; over a mapping that copies each object;
# beneath one. A chain reads its connection's JSON, and GIVEN its test's. Where the test gives the data the connection
# holds OTHER, so that an answer says which of the two was read.
ROUTES = ("direct", "held", "over", "under")
GIVEN = {"over_given": "over", "under_given": "under"}
CONNECTIONS = {"held": "nested::Json", "over": "nested::Json", "under": "nested::Json"}
OTHER = [{"id": 99, "main": {"name": "Z", "code": "z1", "city": "Oslo", "staff": [{"who": "Zed", "age": 50}]},
          "firms": [{"name": "Z", "code": "z2", "city": "Oslo", "staff": [{"who": "Zoe", "age": 51}]}]}]


def mapped(shape: Shape, route: str) -> str:
    """The mapping a route's services run over."""
    return f"{shape.name}_{'direct' if route == 'held' else GIVEN.get(route, route)}"




def objects(shape: Shape) -> list[dict]:
    """The target objects a query of the shape answers, as a graph of its tree."""
    def keeps(cls: str, o: dict) -> bool:
        return cls not in shape.filters or bool(shape.filters[cls].value(o))

    def made(cls: str, o: dict, tree: dict) -> dict:
        out = {}
        for prop, below in tree.items():
            v = shape.line(cls, prop).value(o)
            if below:
                child = CHILD[prop]
                if prop in MANY:
                    v = [made(child, c, below) for c in v if keeps(child, c)]
                else:
                    v = made(child, v, below) if v and keeps(child, v) else None
            out[prop] = v
        return out
    lower = [made("Group", g, {"id": None, **shape.tree}) for g in RECORDS
             if keeps("Group", g) and (shape.where is None or shape.where.value(g))]

    def again(cls: str, o: dict, tree: dict) -> dict:
        out = {}
        for prop, below in tree.items():
            line = shape.above.get(cls, {}).get(prop)
            v = line.value(o) if line else o[prop]
            if below and v is not None:
                v = [again(CHILD[prop], c, below) for c in v] if prop in MANY else again(CHILD[prop], v, below)
            out[prop] = v
        return out
    return [again("Group", o, {"id": None, **shape.tree}) for o in lower] if shape.above else lower


def leaves(o: dict, path: str) -> list:
    """What a path reads of an object as a projection has it: each step's values, and None where a step has none."""
    at: list = [o]
    for step in path.split("."):
        at = [v for x in at for v in ([None] if x is None else x[step] if isinstance(x[step], list) and x[step]
                                      else [None] if isinstance(x[step], list) else [x[step]])]
    return at


def rows(shape: Shape, form: str = "tds") -> tuple[str, list[dict]] | None:
    """What follows the projection of the shape's path, and its rows: a row a value, and one where there is none;
    then kept by a value, sorted and cut, or counted by value. None where the rows leave a form nothing to tell."""
    out = [{"id": o["id"], "leaf": v} for o in objects(shape) for v in leaves(o, shape.path)]
    if form in ("tds", "relation"):
        return "", out
    said = [r["leaf"] for r in out if r["leaf"] is not None]
    if form == "kept":
        wanted = next((v for v in said if said.count(v) < len(out)), None)
        if wanted is None:
            return None
        literal, get = (str(wanted), "getInteger") if isinstance(wanted, int) else (f"'{wanted}'", "getString")
        return f"->filter(r | $r.{get}('leaf') == {literal})", [r for r in out if r["leaf"] == wanted]
    if form == "cut":
        # an order of the rows that no engine's place for a null decides
        ids = {r["id"] for r in out if r["leaf"] is None} & {r["id"] for r in out if r["leaf"] is not None}
        if ids or len(out) < 5:
            return None
        ordered = sorted(sorted((r for r in out), key=lambda r: (r["leaf"] is not None, r["leaf"])),
                         key=lambda r: -r["id"])
        return "->sort([desc('id'), asc('leaf')])->limit(4)", ordered[:4]
    groups = {v: sum(r["leaf"] == v for r in out) for v in dict.fromkeys(r["leaf"] for r in out)}
    if len(groups) < 2 or None in groups and list(groups.values()).count(groups[None]) > 1:
        return None
    counted = sorted(((v, n) for v, n in groups.items() if v is not None), key=lambda g: g[0])
    counted = sorted([*counted, *((None, groups[None]) for _ in [0] if None in groups)], key=lambda g: -g[1])
    return ("->groupBy(['leaf'], [agg('n', r | $r.getInteger('id'), y | $y->count())])->sort([desc('n'), asc('leaf')])",
            [{"leaf": v, "n": n} for v, n in counted])


def classes(package: str, properties: dict[str, str]) -> str:
    return "\n".join(f"Class {package}::{name}\n{{\n" + "".join(
        f"   {p.strip()};\n" for p in text.format(p=package).split(";") if p.strip()) + "}" for name, text in properties.items())


def mapping(name: str, source: str, target: str, lines: dict[str, dict[str, str]], filters: dict[str, str]) -> str:
    sets = "\n".join(f"   *{target}::{cls}: Pure\n   {{\n      ~src {source}::{cls}\n"
                     + (f"      ~filter {filters[cls]}\n" if cls in filters else "")
                     + ",\n".join(f"      {p}: {e}" for p, e in said.items()) + "\n   }" for cls, said in lines.items())
    return f"Mapping nested::map::{name}\n(\n{sets}\n)"


def route_mappings(shape: Shape, route: str) -> str:
    """The mapping of the shape by one route, and the copy it is over or beneath."""
    reads = shape.reads()
    shaped = {cls: {p: shape.line(cls, p).pure for p in props} for cls, props in reads.items()}
    filters = {cls: f.pure for cls, f in shape.filters.items()}
    name = f"{shape.name}_{route}"
    if route == "direct":
        return mapping(name, SRC, TO, shaped, filters)
    if route == "over":
        return mapping(name, MID, TO, shaped, filters)
    plain = {cls: {p: shape.above[cls][p].pure if p in shape.above.get(cls, {}) else f"$src.{p}" for p in props}
             for cls, props in reads.items()}
    for prop in ("code", "city"):
        if "Firm" in shaped:
            shaped["Firm"].setdefault(prop, f"$src.{prop}")
    return mapping(f"{name}_First", SRC, MID, shaped, filters) + "\n\n" + mapping(name, MID, TO, plain, {})


COPY = mapping("Copy", SRC, MID, {"Group": {p: f"$src.{p}" for p in ("id", "main", "firms")},
                                  "Firm": {p: f"$src.{p}" for p in ("name", "code", "city", "staff")},
                                  "Person": {p: f"$src.{p}" for p in ("who", "age")}}, {})


def runtime(shape: Shape, route: str) -> str:
    name, over = f"{shape.name}_{route}", mapped(shape, route)
    chain = {"over": "nested::map::Copy", "under": f"nested::map::{over}_First"}.get(GIVEN.get(route, route), "")
    first = f"\n            chain:\n               #{{\n                  ModelChainConnection\n                  {{\n                     mappings: [ {chain} ];\n                  }}\n               }}#," if chain else ""
    return f"""Runtime nested::run::{name}
{{
   mappings: [ nested::map::{over} ];
   connections:
   [
      ModelStore:
         [{first}
            json: {CONNECTIONS.get(route, "nested::Other")}
         ]
   ];
}}"""


def tree_text(cls: str, tree: dict) -> str:
    return ", ".join(p + (f" {{ {tree_text(CHILD[p], below)} }}" if below else "") for p, below in tree.items())


def query(shape: Shape, form: str) -> str:
    text = f"|{TO}::Group.all()" + (f"->filter(x | {shape.where.pure})" if shape.where else "")
    if form == "graph":
        tree = f"#{{ {TO}::Group {{ {tree_text('Group', {'id': None, **shape.tree})} }} }}#"
        return f"{text}->graphFetch({tree})->serialize({tree})"
    return text + (f"->project(~[id: x | $x.id, leaf: x | $x.{shape.path}])" if form == "relation" else
                   f"->project([x | $x.id, x | $x.{shape.path}], ['id', 'leaf'])" + rows(shape, form)[0])


def data_text(records: list[dict]) -> str:
    return json.dumps(records, separators=(",", ":"))


ROUTE_WORDS = {"direct": "", "held": "_Held", "over": "_Over", "under": "_Under", "over_given": "_Over_Given",
               "under_given": "_Under_Given"}
FORM_WORDS = {"graph": "", "tds": "_Tds", "kept": "_Kept", "cut": "_Cut", "totals": "_Totals", "relation": "_Relation"}


def services() -> list[tuple[str, Shape, str, str]]:
    """(name, shape, route, form) of each."""
    out = [(f"NJ_{s.name}{ROUTE_WORDS[r]}{FORM_WORDS[f]}", s, r, f) for s in SHAPES for r in s.routes
           for f in (("graph", "tds", "kept", "cut", "totals") if r == "direct" else ("graph",))
           if f == "graph" or rows(s, f) is not None]
    out.append((f"NJ_{SHAPES[0].name}_Relation", SHAPES[0], "direct", "relation"))
    out += [(f"NJ_{SHAPES[0].name}{ROUTE_WORDS[r]}", SHAPES[0], r, "graph") for r in GIVEN]
    for name, shape, _r, form in out:
        if len(objects(shape)) < 2:
            raise ValueError(f"{name}: one object, which legend-engine serializes with no array around it (F29)")
    if len({s[0] for s in out}) != len(out):
        raise ValueError("two services of one name")
    return out


def service(name: str, shape: Shape, route: str, form: str) -> str:
    graph = form == "graph"
    data = "" if route in CONNECTIONS else """         data:
         [
            connections:
            [
               json:
                  Reference
                  #{
                     nested::Records
                  }#
            ]
         ]
"""
    answer = {"builder": {"_type": "json"}, "values": objects(shape)} if graph else rows(shape, form)[1]
    return f"""Service stress::{name}
{{
   pattern: '/stress/nested/{name.lower()}';
   documentation: '{name.removeprefix("NJ_").replace("_", " ")}.';
   execution: Single
   {{
      query: {query(shape, form)};
      mapping: nested::map::{mapped(shape, route)};
      runtime: nested::run::{shape.name}_{route};
   }}
   testSuites:
   [
      {name}_suite:
      {{
{data}         tests:
         [
            expected_rows:
            {{
{"" if graph else "               serializationFormat: PURE_TDSOBJECT;" + chr(10)}               asserts:
               [
                  matchesOracle:
                     EqualToJson
                     #{{
                        expected:
                           ExternalFormat
                           #{{
                              contentType: 'application/json';
                              data: '{json.dumps(answer, separators=(",", ":"))}';
                           }}#;
                     }}#
               ]
            }}
         ]
      }}
   ]
}}"""


# what a shape is of the feature catalogue, beside the way its JSON is reached
READS = {
    "One": "a nested object", "Many": "a list of nested objects", "Both": "a list of nested objects",
    "Computed": "a nested object's computed property", "LineFilter": "a filter in a line",
    "ChildFilter": "a nested object's ~filter", "RootFilter": "a ~filter on a nested value", "Size": "a size",
    "Value": "a nested value", "Values": "values of nested lists", "First": "the first of a list",
    "Where": "a query's filter on a nested value", "Chain": "two mappings that compute",
}
CHAINS = {"over": "over a chain", "under": "under a chain"}


def features() -> dict[str, set[str]]:
    """What parity.py counts each service for."""
    out = {}
    for name, shape, route, _form in services():
        said = {"E2  Pure/M2M ~src", f"NJ {READS[shape.name.split('_')[0]]}",
                "NJ a connection's JSON" if route in CONNECTIONS else "NJ a test's JSON"}
        if GIVEN.get(route, route) in CHAINS:
            said.add(f"NJ {CHAINS[GIVEN.get(route, route)]}")
        if shape.name.endswith("_Deep") or shape.name == "Values_Main":
            said.add("NJ two levels")
        out[f"stress::{name}"] = said
    return out


HEADER = """// Model-to-model over a JSON record with objects inside it: {n} services. A child object, a list of them, two levels
// of them, and what a line or a ~filter reads of them; over the JSON itself, over a second mapping and beneath one.
// Expectations are computed beside the generator -- see scripts/corpus/nested.py.
//
// GENERATED by scripts/corpus/build.py -- do not edit by hand.
"""


def render(every=None) -> str:
    every = every or services()
    used = list(dict.fromkeys((s.name, GIVEN.get(r, r)) for _n, s, r, _f in every if r != "held"))
    by = {s.name: s for s in SHAPES}

    def connection(name: str, records: list[dict]) -> str:
        return (f"JsonModelConnection {name}\n{{\n   class: {SRC}::Group;\n"
                f"   url: 'data:application/json,{data_text(records)}';\n}}")
    return "\n\n".join([
        HEADER.format(n=len(every)),
        "###Pure\n" + "\n".join([classes(SRC, SOURCE), classes(MID, BETWEEN), classes(TO, PROPERTIES)]),
        "###Mapping\n" + COPY, "\n\n".join(route_mappings(by[s], r) for s, r in used),
        "###Connection\n" + connection("nested::Json", RECORDS) + "\n\n" + connection("nested::Other", OTHER),
        f"###Data\nData nested::Records\n{{\n   ExternalFormat\n   #{{\n      contentType: 'application/json';\n      data: '{data_text(RECORDS)}';\n   }}#\n}}",
        "###Runtime", "\n\n".join(runtime(by[s], r) for s, r in dict.fromkeys((s.name, r) for _n, s, r, _f in every)),
        "###Service", "\n\n".join(service(*e) for e in every)]) + "\n"
