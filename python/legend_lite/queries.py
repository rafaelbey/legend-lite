"""A QUERY RUN WHERE ITS ROWS ARE, from Python (docs/designs/2026-12-26-query-from-anywhere.md): planned by the native
library, then run on a session of its own in the database its runtime names. DuckDB, and Postgres and Snowflake by a
connection the caller opens with psycopg or Snowflake's connector, whose own grants say what whoever asks may read; any other
database is refused by name.

    import legend_lite as ll

    ll.run_query(model, "|#I{trades::Trades.TRADE}#->latest()", "trades::OnPostgres",
                 opens=lambda: psycopg.connect("host=lake.example dbname=lake"))
    ll.run_query(model, "|#I{trades::Trades.TRADE}#->latest()", "trades::OnPostgres", server=lite)
    ll.run_query(model, "{least: Integer[1]|#I{trades::Trades.TRADE}#->filter(t|$t.QTY >= $least)}", "trades::OnPostgres",
                 {"least": 100}, server=lite)

Given lite's server (server.py), it is planned and run there instead, on any database the server reaches.
"""

from __future__ import annotations

from collections.abc import Callable
from typing import Any

from . import compiler
from ._params import Given, plain
from ._plans import PlanParamsRefused
from ._runs import LoadRefused, constant_rows, run_rows
from ._sessions import one_road, session
from .server import LiteServer


def run_query(
    model: str,
    query: str | compiler.Tree,
    runtime: str | None = None,
    params: dict[str, Any] | None = None,
    *,
    opens: Callable[[], Any] | None = None,
    server: LiteServer | None = None,
) -> list[dict[str, Any]]:
    """``query`` of ``model``, Pure text or its tree, run on ``runtime``, a deployment or a runtime: its rows, each by its
    columns' names. With none it runs where it says itself, by its data space or its runtime, or where the data products it
    reads are deployed. A whole number is an ``int`` of any size, a decimal a ``Decimal`` with its digits, a date-time a
    ``datetime`` in UTC with no zone, and a document its JSON.

    ``params`` are the query's parameters by their names, each as an answer has one of its type, or as its text: every one
    that is missing or that its parameter does not take is named at once, and nothing is sent.

    ``opens`` opens a session, a connection of its own to the runtime's database as whoever asks, closed when the query has
    ended: DuckDB's, without which the file the model names is opened, psycopg's, or that of Snowflake's connector. Tables in
    a catalog are reached as a load reaches them. ``server`` in its place is lite's server, which runs the query as whoever asks it."""
    if server is not None:
        one_road(opens)
        return server.rows_of(model, query, runtime, {name: plain(v) for name, v in (params or {}).items()})
    tree = compiler.parse(query) if isinstance(query, str) else query
    plan = compiler.query_plan(model, tree, runtime)
    given = Given(plan, params)
    if (held := constant_rows(plan)) is not None:
        return held
    root = plan["root"]
    if root["_type"] not in ("tdsResult", "keyed"):
        raise PlanParamsRefused(f"a query's plan runs here as one typed result, not a {root['_type']}")
    target = root["keys" if root["_type"] == "keyed" else "sql"]["target"]
    connection = target["database"].get("connection")
    if connection is None or target["loads"]:
        raise LoadRefused(
            f"{runtime or 'the query'} names no database that holds its rows already, and a query runs on one"
        )
    with session(connection, opens, query=True) as database:
        return run_rows(plan, given, database)
