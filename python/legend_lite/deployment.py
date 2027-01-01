"""A LOAD, A REFRESH AND A DEPLOY, from Python (docs/designs/2026-12-25-load-and-refresh-from-anywhere.md): each planned by
the native library, the plan the server's `load`, `refresh` and `deploy` commands run, then run on a session of its own in
the deployment's database, all of it or nothing. The plan holds all the SQL: this opens the session and hands it the
files. DuckDB, and Postgres and Snowflake by a connection the caller opens with psycopg or Snowflake's connector; any other
database is refused by name.

A load or a refresh then goes on to the ingests marked ``autoTrigger=true`` whose views read what it landed, and
refreshes each: their rows come after its own. One whose barrier does not hold waits, which is no failure: its rows say in
``waits_for`` which batches the barrier was given.

    import legend_lite as ll

    ll.load(model, "trades::OnDuckDb", "trades::Trades", {"TRADES": "trades.csv"}, request="eod-2026-12-22")
    ll.refresh(model, "trades::OnDuckDb", "trades::Views")
    ll.deploy(model, "trades::OnDuckDb")
    ll.deploy(model, "trades::OnPostgres", opens=lambda: psycopg.connect("host=lake.example dbname=lake"))
    ll.deploy(model, "trades::OnPostgres", server=lite)

``rights`` lists what each account of a deployment needs a right to, for whoever gives rights in its database: it opens no
connection, and nothing here runs what it lists.

Given lite's server (server.py), a command is planned and run there instead, as whoever asks, and so is what follows it.
"""

from __future__ import annotations

import contextlib
import hashlib
import os
import re
import warnings
from collections.abc import Callable, Iterable, Mapping, Sequence
from pathlib import Path
from typing import Any

from . import compiler
from ._planned import PlanText
from ._runs import LoadRefused, command_connection, run_command
from ._sessions import one_road, session
from .server import LiteServer

Rows = list[dict[str, Any]]
Unjoined = list[tuple[str, str]]
OneOrMore = str | os.PathLike[str] | Sequence[str | os.PathLike[str]]


class NotRefreshed(RuntimeError):
    """A load or a refresh has landed, and an ingest that follows it is not refreshed. Nothing is undone: ``rows`` are what
    landed, the command's own and then each refresh's, and ``failed`` says why each of the others is not, by its name. The
    same command given again brings them up."""

    def __init__(self, rows: Rows, failed: Mapping[str, str], why: str) -> None:
        super().__init__(f"this has landed, and what follows it is not refreshed: {why}")
        self.rows = rows
        self.failed = dict(failed)


def load(
    model: str,
    deployment: str,
    ingest: str,
    files: Mapping[str, OneOrMore] | None = None,
    *,
    addresses: Mapping[str, str | Sequence[str]] | None = None,
    rows: Mapping[str, int] | None = None,
    request: str | None = None,
    may_be_empty: Iterable[str] = (),
    may_be_missing: Iterable[str] = (),
    attributes: Mapping[str, Any] | None = None,
    opens: Callable[[], Any] | None = None,
    server: LiteServer | None = None,
) -> Rows:
    """A delivery of ``ingest`` landed as its next batch, whole or not at all: ``files``, each of its datasets' file by its
    path, or a list of them, or in their place ``addresses``, by the address Snowflake reads one at itself, such as
    ``@LANDING/2026-12-22/fills.csv``. ``rows``: how many rows a dataset's files were sent with, all together; with any other
    number the load is refused. A row for each
    dataset: the batch it is, whether it had landed already, how many rows came and how many were added, changed or ended.

    ``request`` is the delivery's id: one that has landed lands nothing again, and is refused with other files. It is made
    of the files' SHA-256 unless said, and must be said where one is named by its address. ``may_be_empty``: the datasets
    whose file may have no rows, which is refused of any other, or whose snapshot may have fewer than their ingest keeps; a
    model says it for good by its tag, ``lake::landing.keepAtLeast = 'PRICE 0%'``. A file is read by its columns' names: one
    that its dataset has not is not read, and the row says so in ``not_read``; one that the file has not is refused, but of
    ``may_be_missing``, which is then empty in each of its rows. ``attributes``: what the batch says of itself,
    ``{"businessDate": "2026-12-24"}`` say, a document of the class its ingest names (``batchAttributesType``), kept in its
    record; refused where it does not fit, and where the delivery has landed with another. ``opens`` opens a session, a
    connection of its own to the deployment's database as whoever loads, for the load and for each refresh that follows
    it, closed when that ends: DuckDB's, without which the file the model names is opened, psycopg's, or that of
    Snowflake's connector. ``server`` in its place is lite's server, which is sent the files and runs it all.

    Tables in a catalog are reached by DuckDB, signed in to it with the id and the secret in the environment variables that
    the model names. Once a load has landed, a warning says of a table whose small files could not be compacted, and why."""
    held = [(dataset, Path(path)) for dataset, given in (files or {}).items() for path in _each(given)]
    names = _names([path for _, path in held])
    said = [{"dataset": dataset, "name": names[path], **_measured(path)} for dataset, path in held]
    there = [{"dataset": dataset, "address": at} for dataset, given in (addresses or {}).items() for at in _each(given)]
    asked: dict[str, Any] = {"ingest": ingest, "files": [*said, *there], "mayBeEmpty": list(may_be_empty)}
    if missing := list(may_be_missing):
        asked["mayBeMissing"] = missing
    if rows:
        asked["rows"] = dict(rows)
    if request is not None:
        asked["request"] = request
    if attributes is not None:
        asked["attributes"] = dict(attributes)
    by_digest = {file["digest"]: path for file, (_, path) in zip(said, held, strict=True)}
    return _run(model, deployment, {"load": asked}, by_digest, opens, server)


def refresh(
    model: str,
    deployment: str,
    ingest: str,
    *,
    may_be_empty: Iterable[str] = (),
    attributes: Mapping[str, Any] | None = None,
    ignore_barrier: bool = False,
    opens: Callable[[], Any] | None = None,
    server: LiteServer | None = None,
) -> Rows:
    """``ingest``'s materialized views worked out from what has landed, their new rows its next batch: a row for each view,
    as a load answers one for each dataset. Nothing lands where nothing they read has changed. ``attributes`` as a
    load's. It is refused where the ingest's barrier does not hold; ``ignore_barrier`` lands it all the same, and each
    view's record says so."""
    asked: dict[str, Any] = {"ingest": ingest, "mayBeEmpty": list(may_be_empty)}
    if attributes is not None:
        asked["attributes"] = dict(attributes)
    if ignore_barrier:
        asked["barrier"] = "ignore"
    return _run(model, deployment, {"refresh": asked}, {}, opens, server)


def deploy(
    model: str, deployment: str, *, opens: Callable[[], Any] | None = None, server: LiteServer | None = None
) -> Rows:
    """``deployment``'s tables made where they are missing, which its loads and refreshes land in, each there already given
    the columns the model has and it lacks, and its access points made views of its database, or functions where they take
    parameters, for any tool that speaks SQL: a row for each access point, for each materialized view to be refreshed, and
    for each table in its schemas that none of its ingests has."""
    return _run(model, deployment, {"deploy": {}}, {}, opens, server)


def rights(model: str, deployment: str, *, server: LiteServer | None = None) -> dict[str, Any]:
    """The rights that each account of ``deployment`` needs in its database, worked out from the model alone: nothing has
    to be deployed, no database is asked, and no statement of these is run, by this or by a deploy, a load or a refresh.

    ``says`` is what the lists are and who runs them, or why there are none: DuckDB has no accounts. ``accounts`` is a list
    for each, in the order in which they are given: ``account``, what it does (``loads trades::Trades``), which stands
    between ``<`` and ``>`` in a statement where the account's name goes; ``by``, who gives it its rights; ``when``; ``notes``;
    and ``rights``, each with the ``object``, the ``right``, ``why`` the account needs it and the ``statement`` that gives it.
    ``server`` is lite's server, which is asked in this program's place."""
    if server is not None:
        return server.rights(model, deployment)
    return compiler.operation("deployment/rights", {"model": model, "deployment": deployment})


def _run(
    model: str,
    deployment: str,
    command: dict[str, Any],
    files: Mapping[str, Path],
    opens: Callable[[], Any] | None,
    server: LiteServer | None,
) -> Rows:
    """``command`` run, then each command that follows it, sent back as it stands: one that fails undoes nothing, what reads
    its views is passed by, and the rest run."""
    if server is not None:
        one_road(opens)
        return _told(server.command(model, deployment, command, files))
    unjoined: Unjoined = []
    try:
        rows, following, unjoined = _landed(model, deployment, command, files, opens)
        if "refused" in following:
            raise NotRefreshed(rows, {}, following["refused"])
        failed: dict[str, str] = {}
        for each in following["commands"]:
            reads = [name for name in each["after"] if name in failed]
            if reads:
                failed[each["name"]] = f"it reads the views of {' and '.join(reads)}, not refreshed"
                continue
            try:
                more, _, those = _landed(model, deployment, each["command"], {}, opens)
                rows += more
                unjoined += those
            except Exception as e:  # noqa: BLE001 -- said by NotRefreshed, once the rest has run
                failed[each["name"]] = str(e)
        return _ended(rows, failed)
    finally:
        # once the rest has run, since a program may have a warning raised
        for table, why in unjoined:
            warnings.warn(f"the small files of the table {table} are not compacted: {why}", stacklevel=3)


def _told(answer: Mapping[str, Any]) -> Rows:
    """What a run through lite's server answers, as one here does."""
    rows: Rows = list(answer["rows"])
    failed: dict[str, str] = {}
    for each in answer["next"]:
        if "name" not in each:
            raise NotRefreshed(rows, {}, each["failed"])
        if "failed" in each:
            failed[each["name"]] = each["failed"]
        else:
            rows += each["rows"]
    return _ended(rows, failed)


def _ended(rows: Rows, failed: Mapping[str, str]) -> Rows:
    if failed:
        raise NotRefreshed(rows, failed, "; ".join(f"{name}: {why}" for name, why in failed.items()))
    return rows


def _landed(
    model: str,
    deployment: str,
    command: dict[str, Any],
    files: Mapping[str, Path],
    opens: Callable[[], Any] | None,
) -> tuple[Rows, dict[str, Any], Unjoined]:
    """One command planned and run on a session of its own: its rows, what follows it, and each table whose small files are
    not joined, though it has landed, and why. A load refused for what its files hold is run again, read by its rows, and
    the refusal then says which row it is of."""
    plan, following = compiler.command_plan(model, deployment, command)
    try:
        rows, unjoined = _run_plan(plan, files, opens)
    except Exception as refused:
        by_row = following.get("byRow", ())
        # what the database says of a file in its own words may be of a row too
        of_a_file = isinstance(refused, LoadRefused) and str(refused).startswith("the file '")
        if not by_row or not of_a_file and _raised(refused) not in by_row:
            raise
        again, _ = compiler.command_plan(model, deployment, {"load": {**command["load"], "byRow": True}})
        try:
            rows, unjoined = _run_plan(again, files, opens)
        except Exception as told:
            if _raised(told) in by_row:
                raise told from told.__cause__
            raise refused from refused.__cause__
    return rows, following, unjoined


def _raised(refused: Exception) -> str | None:
    return getattr(refused.__cause__, "raise_kind", None)


def _run_plan(plan: PlanText, files: Mapping[str, Path], opens: Callable[[], Any] | None) -> tuple[Rows, Unjoined]:
    connection = command_connection(plan)
    with session(connection, opens) as database:
        return run_command(plan, database, files, compiler.file_lines(connection["databaseType"]))


def _each(given: OneOrMore) -> Sequence[str | os.PathLike[str]]:
    """``given``, one path or address, or several."""
    return [given] if isinstance(given, str | os.PathLike) else given


def _names(paths: list[Path]) -> dict[Path, str]:
    """What each of ``paths`` is told by: its own name, or, where another of them has that name, as much of its path as tells
    the two apart. No more of it leaves this program."""

    def last(path: Path, parts: int) -> str:
        return "/".join(path.parts[-parts:])

    def told(path: Path) -> str:
        for parts in range(1, len(path.parts) + 1):
            its = last(path, parts)
            if path.parts[-parts] in ("..", path.anchor):
                break
            if all(last(other, parts) != its for other in paths if other != path):
                return its
        # a folder that is no name tells nothing: the load then tells them by their places
        return path.name

    return {path: told(path) for path in paths}


def _measured(path: Path) -> dict[str, Any]:
    """A file's size and SHA-256, which its plan names it by, and its first line, by which a CSV one is read."""
    with path.open("rb") as given:
        top = given.read(_FIRST_LINE)
        given.seek(0)
        digest = hashlib.file_digest(given, "sha256").hexdigest()
        measured: dict[str, Any] = {"size": given.tell(), "digest": digest}
    line = top[: _line_end(top)]
    if len(line) < _FIRST_LINE:
        with contextlib.suppress(UnicodeDecodeError):
            measured["firstLine"] = line.decode("utf-8")
    return measured


def _line_end(top: bytes) -> int:
    """Where the first line ends that leaves no quote open, of either kind; or the last one, where each leaves one. Whoever
    knows the file's format ends its header."""
    last, ones, twos = -1, 0, 0
    for end in (found.start() for found in re.finditer(b"[\r\n]", top)):
        ones += top.count(b"'", last + 1, end)
        twos += top.count(b'"', last + 1, end)
        if ones % 2 == 0 and twos % 2 == 0:
            return end
        last = end
    return len(top) if last < 0 else last


# how much of a file its first line is looked for in
_FIRST_LINE = 1 << 16
