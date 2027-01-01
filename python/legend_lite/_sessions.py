"""THE SESSION A PLAN RUNS ON, opened for one run and closed after it, for the doors of a deployment's commands
(deployment.py) and of a query (queries.py): the database the model names. A DuckDB file is opened by its path, or by the
caller, and signed in to the catalog its tables are in by the environment variables that the model names. A connection to
Postgres or to Snowflake is the caller's own, opened with psycopg or Snowflake's connector, as whoever runs it: lite holds no
password. Any other database is refused by name."""

from __future__ import annotations

import contextlib
import os
import threading
from collections.abc import Callable, Iterator, Mapping
from dataclasses import dataclass, field
from typing import Any

from . import _host, _runs, compiler
from ._extra import require_duckdb
from ._planned import Database, Postgres, Snowflake, connect
from ._runs import LoadRefused


def one_road(opens: Callable[[], Any] | None) -> None:
    """Refused where a run is given lite's server and a connection of its own too."""
    if opens is not None:
        raise ValueError(
            "a run goes through lite's server (server=) or on a connection its caller opens (opens=): give one"
        )


@contextlib.contextmanager
def session(connection: dict[str, Any], opens: Callable[[], Any] | None, *, query: bool = False) -> Iterator[Database]:
    """A session on ``connection``, as a plan names it, for a deployment's command or for a ``query``, and closed after it.
    What lite refuses in it is a :class:`LegendError`, on every database the same and through lite's server too: its
    ``raise_`` says which refusal, and its cause is the driver's own error. What the database refuses is the driver's."""
    kind, at = connection["databaseType"], connection["specification"]
    catalogs = connection.get("catalogs", [])
    if catalogs and kind != "DuckDB":
        raise LoadRefused(f"tables in a catalog are reached from Python on DuckDB, and not on {kind}")
    opened = (
        _in_catalogs(at, catalogs, opens, query) if catalogs else contextlib.closing(_opened(kind, at, opens, query))
    )
    try:
        with opened as database:
            yield database
    except Exception as refused:
        raised = getattr(refused, "raise_kind", None)
        if raised is None:
            raise
        first, *rest = raised.lower().split("_")
        said = first + "".join(word.capitalize() for word in rest)
        raise compiler.LegendError(str(refused), compiler.error_kind("DATA"), raise_=said or None) from refused


def _opened(kind: str, at: dict[str, Any], opens: Callable[[], Any] | None, query: bool) -> Database:
    if kind == "DuckDB":
        return _on_duckdb(at, opens, query)
    if kind == "Postgres":
        return _on_postgres(at, opens, "a query" if query else "a command")
    if kind == "Snowflake":
        return _on_snowflake(at, opens, "a query" if query else "a command")
    if query:
        raise LoadRefused(f"a query on a {kind} database is not run from Python yet: lite's server runs it")
    raise LoadRefused(
        f"a deployment on a {kind} database is not run from Python yet: the server's"
        " load, refresh and deploy commands run it"
    )


def _on_duckdb(at: dict[str, Any], opens: Callable[[], Any] | None, query: bool) -> Database:
    """The model's DuckDB file opened, for a query to be read alone, so that many may at once and none is made where there
    is no such file; or the connection ``opens`` answers, refused unless its database holds the setting every one lite opens
    has (DuckDB 2's projection_pullup off: it loses rows)."""
    if opens is None:
        require_duckdb()
        if query:
            return connect(at.get("path"), read_only="path" in at)
        return connect(at["path"])
    database = Database(opens())
    if _host.count(database, {"op": "databaseSetupHeld"}) == 0:
        database.close()
        raise ValueError(
            "this DuckDB connection's database lacks a setting lite needs: DuckDB 2's projection_pullup optimizer loses"
            f" rows of queries lite writes. Run `{'; '.join(_host.statements({'op': 'databaseSetup'}))}` on it first"
        )
    return database


@contextlib.contextmanager
def _in_catalogs(
    at: dict[str, Any], catalogs: list[dict[str, Any]], opens: Callable[[], Any] | None, query: bool
) -> Iterator[Database]:
    """A DuckDB session signed in to each of the ``catalogs`` that a plan's tables are in: the model's file, or the
    connection ``opens`` answers, which may be signed in already, as whom only its caller knows. Refused where it has
    something else by a catalog's name, and on the model's file where that is signed in to as another."""
    if opens is None:
        # what is not set is said before the file is opened, which makes one that is not there
        for catalog in catalogs:
            _who_signs_in(catalog)
    (attached,) = _host.statements({"op": "attachedDatabases"})
    with (
        _signed_in(at.get("path", ":memory:")) if opens is None else contextlib.nullcontext() as signed_in,
        contextlib.closing(_on_duckdb(at, opens, query)) as database,
    ):
        for catalog in catalogs:
            _runs.sign_in(database, catalog, attached, lambda catalog=catalog: _who_signs_in(catalog), signed_in)
        yield database


@dataclass
class _File:
    sessions: int = 0
    signed_in: dict[str, Mapping[str, str]] = field(default_factory=dict)


# DuckDB shares what is attached between the connections to one file, and does not say who signed in
_FILES: dict[str, _File] = {}
_FILES_LOCK = threading.Lock()


@contextlib.contextmanager
def _signed_in(path: str) -> Iterator[dict[str, Mapping[str, str]]]:
    """The id and the secret that lite signed in to each catalog with on the DuckDB file at ``path``, held while a session of
    lite's is open on it."""
    at = os.path.realpath(path)
    with _FILES_LOCK:
        file = _FILES.setdefault(at, _File())
        file.sessions += 1
    try:
        yield file.signed_in
    finally:
        with _FILES_LOCK:
            file.sessions -= 1
            if file.sessions == 0:
                del _FILES[at]


def _who_signs_in(catalog: dict[str, Any]) -> dict[str, str]:
    """The id and the secret that ``catalog`` is signed in to with, each in the environment variable the model names."""
    names = catalog["authentication"]
    values = {}
    for value, reference in (("id", "userNameVaultReference"), ("secret", "passwordVaultReference")):
        variable = (names.get("baseVaultReference") or "") + names[reference]
        values[value] = os.environ.get(variable, "")
        if not values[value].strip():
            raise ValueError(
                f"connection '{catalog['connection']}' signs in with the environment variable {variable}, which is not set"
            )
    return values


def _on_postgres(at: dict[str, Any], opens: Callable[[], Any] | None, what: str) -> Database:
    """The psycopg connection ``opens`` answers."""
    if opens is None:
        raise ValueError(
            f"{what} on Postgres runs on a connection its caller opens, as whoever runs it:"
            f" opens=lambda: psycopg.connect(host={at['host']!r}, port={at['port']}, dbname={at['database']!r})"
        )
    import psycopg

    opened = opens()
    if not isinstance(opened, psycopg.Connection):
        raise TypeError(
            f"{what} on Postgres runs on a psycopg.Connection (psycopg 3), and opens answered a {type(opened).__name__}"
        )
    if opened.info.transaction_status != psycopg.pq.TransactionStatus.IDLE:
        opened.close()
        raise ValueError(
            f"this Postgres connection is in a transaction already, and {what} is one of its own: hand in a new"
            " connection, or one whose work is committed"
        )
    if opened.info.encoding != "utf-8":
        opened.close()
        raise ValueError(
            f"this Postgres connection's text is {opened.info.encoding}, and lite's is UTF-8:"
            " open it with client_encoding='utf8'"
        )
    return Postgres(opened)


def _on_snowflake(at: dict[str, Any], opens: Callable[[], Any] | None, what: str) -> Database:
    """The connection of Snowflake's connector that ``opens`` answers."""
    if opens is None:
        raise ValueError(
            f"{what} on Snowflake runs on a connection its caller opens, as whoever runs it:"
            f" opens=lambda: snowflake.connector.connect(database={at['databaseName']!r},"
            f" warehouse={at['warehouseName']!r}, account=..., user=...)"
        )
    from snowflake.connector import SnowflakeConnection

    opened = opens()
    if not isinstance(opened, SnowflakeConnection):
        raise TypeError(
            f"{what} on Snowflake runs on a snowflake.connector.SnowflakeConnection, and opens answered a"
            f" {type(opened).__name__}"
        )
    return Snowflake(opened, compiler.file_parts())
