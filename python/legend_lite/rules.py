"""A DATA QUALITY RULE CHECKED, from Python (docs/designs/2026-12-24-data-quality-rules.md): how many rows break each of its
validations, or how many objects each constraint it names of a class, or how many rows two relations that it compares do not
hold alike, and as many of those as are asked for. A rule is a query as any other, which ``run_query`` runs: on DuckDB,
its tables in a catalog too, on Postgres and Snowflake by a connection the caller opens, or by lite's server.

    import legend_lite as ll

    for each in ll.check_rule(model, "trades::TradeRules", "trades::OnDuckDb", rows=10):
        print(each["rule"], each["breaks"], each["rows"])
    ll.check_rule(model, "trades::TradeRules", "trades::OnPostgres",
                  opens=lambda: psycopg.connect("host=lake.example dbname=lake"))
    ll.check_rule(model, "trades::TradeRules", "trades::OnPostgres", server=lite)
"""

from __future__ import annotations

import json
from collections.abc import Callable
from decimal import Decimal
from typing import Any

from . import compiler
from .queries import run_query
from .server import LiteServer


def check_rule(
    model: str,
    rule: str,
    deployment: str | None = None,
    *,
    rows: int = 0,
    opens: Callable[[], Any] | None = None,
    server: LiteServer | None = None,
) -> list[dict[str, Any]]:
    """What breaks ``rule``, a data quality rule of ``model``: for each of its validations, as they are written, its name
    (``rule``), how many rows break it (``breaks``), and up to ``rows`` of them (``rows``). A row is what the validation shows,
    by its columns' names, the validation's name (``DQ_RULE_NAME``), and an id that is the same whenever the rule is checked
    (``DQ_LOGICAL_DEFECT_ID``).

    Of a comparison, the same by its own name: a row is what either side holds of it, ``..._SOURCE`` and ``..._TARGET``, and
    how many times (``ROWS_SOURCE``, ``ROWS_TARGET``).

    Of a rule on a class, the same for each constraint it names, by the objects that break it: of up to ``rows`` objects that
    break any, those that break this one, each its ``value`` and its ``defects``, every constraint that it breaks and those
    that the objects it holds do (``path``). A whole number is an ``int``, any other a ``Decimal`` with its digits. One that
    names no constraint is refused.

    ``deployment`` is the one that holds what the rule's query reads. A rule that says where it runs (``->from(...)``, or a
    class's mapping and runtime) is given none. ``opens`` and ``server`` are ``run_query``'s."""
    asked: dict[str, Any] = {"model": model, "rule": rule, "rows": rows}
    if deployment is not None:
        asked["deployment"] = deployment
    said = compiler.operation("rule/query", asked) if server is None else server.rule_query(asked)
    if not said["rules"]:
        raise ValueError(f"the data quality rule {rule} names no constraint, so nothing breaks it")
    found: dict[str, dict[str, Any]] = {name: {"rule": name, "breaks": 0, "rows": []} for name in said["rules"]}
    of_a_class = "counts" in said
    for row in run_query(model, said["counts" if of_a_class else "query"], said["runtime"], opens=opens, server=server):
        its = found[row["DQ_RULE_NAME"]]
        its["breaks"] = row.pop("DEFECT_COUNT")
        if rows and not of_a_class:
            its["rows"].append(row)
    if of_a_class:
        for row in run_query(model, said["query"], said["runtime"], opens=opens, server=server):
            broken = json.loads(*row.values(), parse_float=Decimal)
            for name in {d["id"] for d in broken["defects"] if not d["path"]} & found.keys():
                found[name]["rows"].append(broken)
    return list(found.values())
