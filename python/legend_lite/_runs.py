"""THE HOSTS' RUNNERS, Python's run side (C5-P, 2026-11-15: the plan/exec split on Python, as //core:exec is Java's):
what runs a plan's statements on Python's database and nothing else -- a project database's ONCE load (``run_load``), a
plan of writes (``run_write``), a host's load (``run_host_load``, its streams), and the planner's statements handed in
(``run_statements``, ``ask``, ``open_project``). Each is a run (``@runs``): it is handed what the planner answered and
plans nothing, and this module imports no planner module (//python:run_closure_test; its Bazel library, //python:run,
has no planner in its deps). The load runners were projects.py's until C5-P, which names them still."""

from __future__ import annotations

import contextlib
import contextvars
import hashlib
import itertools
import json
import random
import re
import tempfile
import threading
import time
from collections.abc import Callable, Iterator, Mapping, Sequence
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass
from decimal import Decimal
from pathlib import Path
from typing import Any, cast

from . import _json
from ._params import Given
from ._planned import Database, PlannedSql, PlanText, all_from_plan, from_plan, read_plan, send
from ._plans import PlanParamsRefused, statement_params
from ._raised import declare_sites
from ._runframe import in_run, runs
from ._types import is_boolean, is_decimal, is_integer, is_model_type, is_string, kinds_in, said_in_json

# the plan format this host runs: the planner's (PlanJson.VERSION), as the tab's runner's is (plan-runner.ts PLAN_VERSION,
# held equal by PlanVersionsAgreeTest); a stale one here refuses every fresh plan, which the shared conformance fixture
# runs (test_engine) -- so the two cannot drift apart unseen
# 59 since 2026-11-20 (stage B's B1): a site's facts, no words; the plan's raises its kinds
# 61 since 2026-11-25 (B2b S7a): no raise record carries words as data; CONSTRAINT_UNEVALUABLE went
# 62 since 2026-12-10 (the heavy-failures program's C3): the typed SQL tree's listElements source; the statements as before
# 63 since 2026-12-18 (docs/designs/2026-12-17-deephaven-statement-request.md): a statement may carry its ``request``
# (Deephaven's: the statement as a database that reads a binary protocol is sent it); no Python session sends one, so
# such a statement is refused by name (``_plans.statement_params``), its text never sent
# 64 since 2026-12-19 (docs/designs/2026-12-18-deephaven-landing-phase-5.md, its first unit): a statement's ``request``
# may carry ``reads`` (the places a session writes the number of a table an earlier step made); refused as 63's request
# 65 since 2026-12-22 (docs/designs/2026-12-22-lakehouse-end-to-end.md, step 2): a file's delivery may be ``copies``, its
# bytes sent after a statement to a database on another machine
# 67 since 2026-12-24 (docs/designs/2026-12-24-graph-fetch-order.md): a JSON array's keys in the typed SQL tree are a
# statement's sort keys; the statements as before
# 68 since 2026-12-25 (docs/designs/2026-12-25-load-and-refresh-from-anywhere.md, step 5): a load's step may be ``located``,
# a file the database reads where it is
# 69 since 2026-12-26 (register S389): one kind's raise has two counts behind its site's token (``_raised``)
# 70 since 2026-12-26 (docs/designs/2026-12-26-query-from-anywhere.md): a statement may say that it asks nothing of its
# session; a session here is set up before it all the same
# 71 the same day (the same page): a file's delivery may be its ``text``, which a page alone is planned; refused by name here
# 72 the same day (the same page): a statement that takes values may have each ``named`` once beside it (``_params.Given``)
# 73 the same day (the same page): a named value may be the query's own rows, and one may come with its type: a page's DuckDB's
# 74 since 2026-12-28 (docs/designs/2026-12-27-iceberg-tables.md): a sequence may have statements sent ``first``, each
# committed before its transaction begins, and others ``after`` it has committed, a statement others sent just ``before`` it, and
# a connection name the ``catalogs`` its tables are in, which alone has any of these (``run_command``, ``run_rows``)
PLAN_VERSION = 76


class LoadRefused(ValueError):
    """A plan's load this host does not run, whose data is not the data it was planned against, or whose statement the
    database refused (its words, the data named): refused by name."""


def _plan_of(given: PlanText) -> dict[str, Any]:
    """``given`` read, refused by name unless it is a plan the planner answered (the re-audit's M1, 2026-11-12: a
    PlanText; a dict or a string a host wrote is no plan) and a legend-lite plan of the version this host runs."""
    plan = read_plan(given, "the hosts' runner")
    if not isinstance(plan, dict) or plan.get("format") != "legend-lite-plan" or plan.get("version") != PLAN_VERSION:
        # the tab's runner's words (plan-runner.ts read), the shared fixture's (the tenets audit's LOW 1, 2026-11-11)
        said = {"format": plan.get("format"), "version": plan.get("version")} if isinstance(plan, dict) else {}
        raise LoadRefused(
            f"not a legend-lite execution plan of version {PLAN_VERSION}: {json.dumps(said, separators=(',', ':'))}"
        )
    # the raises its statements can send, worded by the plan (_raised.declare_sites; phase D's option (D))
    declare_sites(plan, "a plan")
    return plan


def _load_of(given: PlanText) -> dict[str, Any]:
    """``given``'s root load, refused by name where its plan has another root."""
    root = _plan_of(given).get("root")
    if not isinstance(root, dict) or root.get("_type") != "load":
        raise LoadRefused("a load's plan is a legend-lite plan with a load at its root")
    return root


@runs("a load")
def run_load(plan: PlanText, execute: Callable[[PlannedSql], Any]) -> None:
    """A plan whose root is the ONCE load a project's database is made with (the native library's ``load``: the platform's
    LoadPlanner.projectData, the load a server's project plan carries), run by ``execute`` on the database Python made
    for it: its steps in order -- a statement as it is; a content blob of statements, its bytes checked against the
    digest and size its reference names, each statement as written, a refusal naming its data; a file's load refused by
    name (no store a host's plan names). The rule is engine-client's plan-runner.ts ``runLoad`` (the tab's), the same plan
    format (B3, 2026-11-11)."""
    root = _load_of(plan)
    if root.get("cadence") != "ONCE":
        raise LoadRefused(f"a load's plan made with a database is ONCE, not {root.get('cadence')}")
    content = root.get("content") or {}
    for step in root["steps"]:
        kind = step.get("_type")
        if kind == "statement":
            execute(from_plan(step["sql"]))
        elif kind == "statements":
            # the data named by its table, in the words Java's runner says (ErrorKind.LOAD_REFUSED; v60: the plan
            # carries the table's name, no prose)
            ref, of = step["ref"], f"the data of the table {step['table']}"
            text = content.get(ref["digest"])
            if text is None:
                raise LoadRefused(
                    f"the load {root['identity']} reads the content {ref['digest']}, which its plan does not carry"
                )
            data = text.encode("utf-8")
            digest = hashlib.sha256(data).hexdigest()
            if digest != ref["digest"] or len(data) != ref["size"]:
                raise LoadRefused(
                    f"{of} is not the data it was planned against: {len(data)} bytes of digest {digest}, "
                    f"where the plan names {ref['size']} bytes of digest {ref['digest']}"
                )
            statements = json.loads(text)
            if not isinstance(statements, list) or not statements or not all(isinstance(x, str) for x in statements):
                raise LoadRefused(f"{of}: a statements blob is a non-empty JSON array of strings")
            # the blob's statements, the plan's own (its content, checked against the digest it names above)
            for sql in all_from_plan(statements):
                try:
                    execute(sql)
                except Exception as refused:
                    # the database's own words, the data named (as the tab's runner says them)
                    raise LoadRefused(f"{of}: {refused}") from refused
        elif kind == "file":
            raise LoadRefused(
                f"the file '{step['ref']['name']}' is a load this host does not run: a host's files are no "
                "store a plan names yet"
            )
        else:
            raise LoadRefused(f"a load's step is a statement, a statements blob or a file, not a {kind}")


# a name the database's Arrow import is given as it is written (duckdb-python's relation ``create``): a plain one alone,
# so this host spells no quoting
_PLAIN = re.compile(r"[A-Za-z_][A-Za-z0-9_]*\Z")


@dataclass(frozen=True)
class Landed:
    """What a stream step landed: its table, the rows the database counted there, and the plane's receipt."""

    plane: str
    schema: str | None
    table: str
    rows: int
    receipt: dict[str, Any]


@dataclass(frozen=True)
class HostLoad:
    """What a host's load left: each value it attached for the connection, ``(held, as)`` -- kept, and attached again on
    every cursor the host opens (``Frames.reading``) -- and what each stream landed."""

    attached: tuple[tuple[str, str], ...]
    landed: tuple[Landed, ...]


@runs("a plan of writes")
def run_write(plan: PlanText, connection: Any) -> None:
    """A PLAN OF WRITES THAT ANSWERS NOTHING, run on ``connection`` (the final audit's item 1(b), 2026-11-12: a
    snapshot's copy, the native library's Boundary.snapCopy): its effects in order, each binding its data: payloads from
    its statement's content by digest (``_plans.statement_params``), in its target's own transaction -- a failure
    rolled back by the plan's own statement and raised, a rollback that fails too said with it. Any other plan is
    refused by name. The rule is engine-client's plan-runner.ts ``runPlan`` for a plan of writes alone (the tab's)."""
    p = _plan_of(plan)
    if p.get("parameters"):
        raise LoadRefused("a plan that takes parameters is not run here: its program binds none")
    root: dict[str, Any] = p.get("root") or {}
    if root.get("first") or root.get("after"):
        raise LoadRefused("a plan of writes alone sends nothing before its transaction or after it")
    steps = cast("list[dict[str, Any]]", root.get("steps")) if root.get("_type") == "sequence" else [root]
    for step in steps:
        if step.get("_type") != "effect" or step.get("script") is not None:
            raise LoadRefused(f"a plan of writes alone is effects of one statement each, not a {step.get('_type')}")
    targets = {json.dumps(step["sql"]["target"], sort_keys=True) for step in steps}
    if len(targets) != 1:
        raise LoadRefused("a plan's steps run on one database: these name several")
    target = steps[0]["sql"]["target"]
    if target.get("transaction") is None:
        raise LoadRefused("a plan's writes run in its target's transaction, and its target declares none")
    for sql in all_from_plan(target["session"]):
        send(connection, sql)
    with _transaction(connection, target["transaction"]):
        for step in steps:
            sql = step["sql"]
            _sent(connection, sql, sql["statement"], statement_params(sql))


def _sent(database: Database, sql: Mapping[str, Any], text: str, values: Sequence[Any]) -> list[tuple[Any, ...]]:
    """The rows of a plan's statement ``sql``, its ``text`` sent with its ``values`` right after those it has ``before`` it,
    whose answers stay in the session."""
    for first in all_from_plan(sql.get("before", ())):
        send(database, first).fetchall()
    return send(database, from_plan(text), values, sql.get("sites")).fetchall()


def _bound(connection: Database, bounds: Mapping[str, Sequence[str]] | None, name: str) -> None:
    """The bound ``name`` of a transaction: the plan's statements of it, or its driver's own act where the plan has none."""
    if bounds is not None:
        for sql in all_from_plan(bounds[name]):
            send(connection, sql).fetchall()
    elif name == "begin":
        connection.begin()
    elif name == "commit":
        connection.commit()
    else:
        connection.rollback()


@contextlib.contextmanager
def _transaction(connection: Database, bounds: Mapping[str, Sequence[str]] | None) -> Iterator[None]:
    """The block in one transaction: committed where it ends, taken back where it fails and its failure raised, a rollback
    that fails too said with it. A commit that fails has ended it itself."""
    _bound(connection, bounds, "begin")
    try:
        yield
    except BaseException as failure:
        try:
            _bound(connection, bounds, "rollback")
        except Exception as rollback:  # noqa: BLE001 -- whatever the rollback raises is said with the run's own failure
            raise LoadRefused(f"{failure} -- and rolling its transaction back failed: {rollback}") from failure
        raise
    _bound(connection, bounds, "commit")


# how often a command that another writer clashed with is run again, as Java's runner does (ProgramRunner.RERUNS)
_RERUNS = 6

# DuckDB's words for a transaction refused only because another changed the same thing first (DuckException.CLASHES)
_CLASHES = (
    "Conflict on ",
    "Transaction conflict: ",
    "Catalog write-write conflict ",
    "Attempting to modify table ",
    "PRIMARY KEY or UNIQUE constraint violation: ",
)


def _clashed(failure: BaseException) -> bool:
    """Whether DuckDB refused a transaction only because another changed the same thing first: its kind does not say it
    alone (a commit whose log could not be written has it too), so its words are read, as Java's runner reads them
    (DuckException.clash). Or whether Postgres took one back that waited for another which waited for it."""
    if getattr(failure, "sqlstate", None) == "40P01":
        return True
    words = str(failure)
    # a catalog's answer that another has made the table first, as it is made or as that is committed
    made = "(Conflict_409)" in words and "AlreadyExistsException" in words
    if type(failure).__name__ != "TransactionException":
        return made and words.startswith("HTTP Error: ")
    cause = words.removeprefix("TransactionContext Error: ").removeprefix("Failed to commit: ")
    # and that a table is no longer as this transaction read it, in the catalog's words or, where it has another column, DuckDB's
    moved = (
        "(Conflict_409)" in cause and "CommitFailedException" in cause
    ) or " changed incompatibly while retrying commit" in cause
    return cause.startswith(_CLASHES) or (
        cause.startswith("Failed to commit Iceberg transaction: ") and (made or moved)
    )


def command_connection(plan: PlanText) -> dict[str, Any]:
    """The connection a command's plan runs on, as the model declares it: what its caller opens a session by."""
    first = _plan_of(plan)["root"]["steps"][0]
    return (first["target"] if first["_type"] == "load" else first["sql"]["target"])["database"]["connection"]


def _command(plan: dict[str, Any], database: Database) -> tuple[dict[str, Any], dict[str, Any]]:
    """A command's sequence and its one target, refused by name, before anything is sent, where one is no step of a load,
    a refresh or a deploy on ``database``."""
    root: dict[str, Any] = plan.get("root") or {}
    if plan.get("parameters") or root.get("_type") != "sequence":
        raise LoadRefused(
            f"a deployment's command is a sequence of steps with no parameters, not a {root.get('_type')}"
        )
    steps = cast("list[dict[str, Any]]", root["steps"])
    for step in steps:
        kind = step["_type"]
        if kind == "load":
            if step["cadence"] != "AT_STEP":
                raise LoadRefused(f"a load among a plan's steps is AT_STEP, not {step['cadence']}")
            for part in step["steps"]:
                delivery = part["delivery"]["_type"] if part["_type"] == "file" else part["_type"]
                if delivery not in ("statement", *database.deliveries):
                    raise LoadRefused(
                        f"this database is delivered a file by {database.deliveries}, not by '{delivery}'"
                    )
        elif kind not in ("effect", "check", "update", "tdsResult") or step.get("script") or step.get("count"):
            raise LoadRefused(f"a deployment's command has no step like this {kind}")
    after = [joining["effect"] for joining in root.get("after", [])]
    alone = [*root.get("first", []), *after]
    for step in alone:
        if step["_type"] != "effect":
            raise LoadRefused(f"a command sends statements alone outside its transaction, and no {step['_type']}")
    if any(step.get("script") for step in after):
        raise LoadRefused("a command sends no script once it has landed")
    if [s["_type"] for s in steps].count("tdsResult") != 1:
        raise LoadRefused("a deployment's command answers one typed result")
    targets = [step["target"] if step["_type"] == "load" else step["sql"]["target"] for step in [*steps, *alone]]
    if any(t != targets[0] for t in targets):
        raise LoadRefused("a plan's steps run on one database: these name several")
    return root, targets[0]


@contextlib.contextmanager
def _checked(ref: Mapping[str, Any], files: Mapping[str, Path]) -> Iterator[str]:
    """A copy of ``ref``'s file, this host's alone, its bytes the plan's or refused by name: so what the database reads is
    what was checked, at a path it does not take for a pattern."""
    source = files.get(ref["digest"])
    if source is None:
        raise LoadRefused(f"the plan's data '{ref['name']}' is not among the files this run was given")
    digest, size = hashlib.sha256(), 0
    with tempfile.TemporaryDirectory(prefix="legend-load-", ignore_cleanup_errors=True) as folder:
        copy = Path(folder, "delivery")
        with open(source, "rb") as given, open(copy, "wb") as out:
            while part := given.read(1 << 20):
                digest.update(part)
                size += len(part)
                out.write(part)
        if size != ref["size"] or digest.hexdigest() != ref["digest"]:
            raise LoadRefused(
                f"the plan's data '{ref['name']}' is not the data it was planned against: {size} bytes of digest "
                f"{digest.hexdigest()}, where the plan names {ref['size']} bytes of digest {ref['digest']}"
            )
        yield str(copy)


@runs("a deployment's command")
def run_command(
    plan: PlanText, database: Database, files: Mapping[str, Path], lines: Callable[[Mapping[str, Any], str], None]
) -> tuple[list[dict[str, Any]], list[tuple[str, str]]]:
    """A load's, a refresh's or a deploy's plan run on ``database``, a session of its own: its steps in order in one
    transaction, all of them or none, and its answer's rows once it has committed, each by its columns' names. ``files``:
    each file its loads read, by its SHA-256. ``lines`` checks one before it is read or sent: given it as its plan names it
    and its path, it refuses a line the database would take for another. Run again where another writer of a DuckDB file or
    of a catalog's tables clashed with it, as Java's runner does: it was taken back whole, and its answer was told to nobody.

    A deploy makes a catalog's tables ``first``, each by a commit of its own, and a load has their small files joined
    ``after`` it has committed. That undoes nothing where it fails: beside the rows, each table whose files are not, and
    why."""
    root, target = _command(_plan_of(plan), database)
    first, steps = root.get("first", []), root["steps"]
    answer: list[dict[str, Any]] = []

    def deliver(part: dict[str, Any]) -> None:
        if part["_type"] == "statement":
            send(database, from_plan(part["sql"])).fetchall()
            return
        if part["_type"] == "located":
            return  # the statements after it read the file where it is
        ref, delivery = part["ref"], part["delivery"]
        # the database reads the file by its path, or is sent its bytes, which the statements after it read
        copied = delivery["_type"] == "copies"
        with _checked(ref, files) as path:
            lines(ref, path)
            try:
                if copied:
                    database.copy_in(from_plan(delivery["statement"]), ref, path)
                for sql in all_from_plan(delivery["then" if copied else "statements"]):
                    send(database, sql, None if copied else [path], delivery.get("sites")).fetchall()
            except Exception as refused:
                # the database's own words name the copy, not the file; a raise of lite's own names it already
                if hasattr(refused, "raise_kind") or str(refused).startswith(f"the file '{ref['name']}'"):
                    raise
                raise LoadRefused(f"the file '{ref['name']}': {refused}") from refused
            finally:
                for sql in all_from_plan([] if copied else delivery["after"]):
                    send(database, sql).fetchall()

    def scripted(script: Mapping[str, Any]) -> None:
        # in the bracket its plan writes, and what ends that bracket where it fails: its commit may have ended it
        try:
            _sent(database, script, script["bracketed"], ())
        except Exception:
            if script.get("abort"):
                with contextlib.suppress(Exception):
                    _sent(database, script, script["abort"], ())
            raise

    for sql in all_from_plan(target["session"]):
        send(database, sql).fetchall()
    if first:
        # refused where the caller left a transaction open, which they would join
        with _transaction(database, target.get("transaction")):
            pass
    for left in range(_RERUNS, -1, -1):
        try:
            for made in first:
                if made.get("script"):
                    scripted(made["script"])
                else:
                    _sent(database, made["sql"], made["sql"]["statement"], statement_params(made["sql"]))
            with _transaction(database, target.get("transaction")):
                for step in steps:
                    if step["_type"] == "load":
                        _delivered(step["steps"], deliver, database)
                        continue
                    sql = step["sql"]
                    rows = _sent(database, sql, sql["statement"], statement_params(sql))
                    if step["_type"] == "tdsResult":
                        names = [column["name"] for column in step["columns"]]
                        answer = [dict(zip(names, row, strict=True)) for row in rows]
            break
        except Exception as refused:
            # another team landed what this read twice, so that nothing did
            moved = getattr(refused, "raise_kind", None) == "PRODUCT_MOVED"
            if left == 0 or not (moved or _clashed(refused)):
                raise
        # part of the pause is this run's own, so that two that clashed do not meet again
        time.sleep(0.005 * 2 ** (_RERUNS - left) * (1 + 3 * random.random()))
    return answer, _joined(database, root.get("after", []))


def _delivered(parts: Sequence[dict[str, Any]], deliver: Callable[[dict[str, Any]], None], database: Database) -> None:
    """A load's ``parts`` in order, but for the small files that come one after another: those go side by side where the
    database takes them so, and the first of them that failed is told."""

    def together(part: Mapping[str, Any]) -> bool:
        return (
            database.at_once > 1
            and part["_type"] == "file"
            and part["delivery"]["_type"] == "copies"
            and not part["delivery"]["then"]
            and part["ref"]["size"] <= database.small
        )

    for beside, run in itertools.groupby(parts, together):
        if not beside:
            for part in run:
                deliver(part)
            continue
        with ThreadPoolExecutor(database.at_once) as threads:
            # each in this run, whose name is a variable of its thread's
            sent = [threads.submit(contextvars.copy_context().run, deliver, part) for part in run]
            try:
                for one in sent:
                    one.result()
            except BaseException:
                threads.shutdown(wait=False, cancel_futures=True)
                raise


def _joined(database: Database, after: Sequence[Mapping[str, Any]]) -> list[tuple[str, str]]:
    """Each table's small files joined, now that the command has landed: each table whose files are not, and why. A clash is
    not said: the next command joins them."""
    unjoined = []
    for joining in after:
        sql = joining["effect"]["sql"]
        try:
            _sent(database, sql, sql["statement"], statement_params(sql))
        except Exception as refused:  # noqa: BLE001 -- the command has landed, whatever this raises
            if not _clashed(refused):
                unjoined.append((joining["joins"], str(refused)))
    return unjoined


def constant_rows(plan: dict[str, Any]) -> list[dict[str, Any]] | None:
    """The rows of a value that a plan holds itself, which no database is asked for: a String's cell is its text, a
    Boolean's ``true`` or ``false``, and the planner writes no other. None where a database answers the plan."""
    root = plan["root"]
    if root["_type"] != "constant":
        return None
    (column,) = root["columns"]

    def cell(text: str | None) -> str | bool | None:
        if text is None or is_string(column["type"]):
            return text
        if is_boolean(column["type"]) and text in ("true", "false"):
            return text == "true"
        raise PlanParamsRefused(
            f"a value of {column['type']} that a plan holds itself ({text!r}) is none a planner writes"
        )

    return [{column["name"]: cell(text)} for (text,) in root["cells"]]


@runs("a query")
def run_rows(plan: Mapping[str, Any], given: Given, database: Database) -> list[dict[str, Any]]:
    """A query's ``plan`` run with the values it is ``given`` on ``database``, a session of its own: its rows, each by its
    columns' names. A pivot whose columns only the data names reads its keys first, then its body written for them, as of one
    moment where the plan asks for that. The columns say which numbers are whole and which are decimals, since a database's
    driver may read either as the other."""
    root = plan["root"]
    keyed = root["_type"] == "keyed"
    if keyed:
        database.snapshot(root["snapshot"])
    for first in all_from_plan(root["keys" if keyed else "sql"]["target"]["session"]):
        send(database, first).fetchall()

    def rows(sql: dict[str, Any], keys: Sequence[Sequence[str]] = ()) -> list[tuple[Any, ...]]:
        text, values = given.sent(sql, keys, numbered=database.numbered)
        return _sent(database, sql, text, values)

    if not keyed:
        return _by_name([(c["name"], c) for c in root["columns"]], rows(root["sql"]))
    fixed = [(o["column"]["name"], o["column"]) for o in root["outputs"] if o["_type"] == "fixed"]
    each = [o for o in root["outputs"] if o["_type"] == "perKey"]
    keys = rows(root["keys"])
    width = len(fixed) + len(keys) * len(each)
    if root["maxColumns"] is not None and width > root["maxColumns"]:
        raise PlanParamsRefused(
            f"a dynamic pivot of {len(keys)} keys answers {width} columns, more than the database's {root['maxColumns']}"
        )
    # the body answers its fixed columns first, and the keys' stand among them
    n, at = len(fixed), root["perKeyAt"]
    named = [(key[o["name"]], o["column"]) for key in keys for o in each]
    return _by_name(fixed[:at] + named + fixed[at:], [r[:at] + r[n:] + r[at:n] for r in rows(root["body"], keys)])


def _by_name(columns: list[tuple[str, Mapping[str, Any]]], rows: list[tuple[Any, ...]]) -> list[dict[str, Any]]:
    kinds = [kinds_in(column.get("slot")) for _, column in columns]
    if any(kinds):
        rows = [_by_kind(kinds, row) for row in rows]
    read = [
        (name, _json.held if said_in_json(column["type"], column.get("slot")) else _number(column["type"]))
        for name, column in columns
    ]
    return [
        {name: v if made is None or v is None else made(v) for (name, made), v in zip(read, row, strict=True)}
        for row in rows
    ]


def _by_kind(kinds: list[list[str]], row: tuple[Any, ...]) -> tuple[Any, ...]:
    """The ``row`` that a statement answers, a value for each column. Of one that may hold several ``kinds`` it answers which
    kind the value is of, by its number, and then a place for each, of which that one holds the value."""
    values, at = [], 0
    for several in kinds:
        value = row[at]
        if several and value is not None:
            number, value = _number(several[int(value)]), row[at + 1 + int(value)]
            value = value if number is None else number(value)
        values.append(value)
        at += 1 + len(several)
    return (*values, *row[at:])


def _number(column_type: str) -> type[int | Decimal] | None:
    """What an exact number of ``column_type`` is in Python, or None where it is none."""
    if is_model_type(column_type):
        return None
    return int if is_integer(column_type) else Decimal if is_decimal(column_type) else None


@runs("a host's load")
def run_host_load(
    plan: PlanText,
    connection: Any,
    *,
    values: Callable[[str], Any] | None = None,
    planes: Mapping[str, Any] | None = None,
) -> HostLoad:
    """A HOST_SESSION load run on ``connection`` (duckdb-python's) -- the user's ruling of 2026-11-11, "This is the right
    plan": a statement as it is; a value this host holds ATTACHED BY NAME (``values``: a Python frame by its name; one it
    does not hold refused by name), kept for the connection (CONNECTION: answered in ``attached``, which the host attaches
    again on every cursor it opens) or for the load alone (DATABASE: let go when the load ends); and a remote plane's
    answer STREAMED into a table (``planes``: the remote planes this host holds by name, each with ``arrow_chunks``) in
    one transaction, kept only when the stream completed and the table holds the rows the plane counted. A load that
    fails leaves nothing attached. Never a row and never a value's bytes in the plan: each is named. The rule is
    engine-client's plan-runner.ts ``runLoad`` (the tab's), the same plan format."""
    root = _load_of(plan)
    if root.get("cadence") != "HOST_SESSION":
        raise LoadRefused(f"a host's load is HOST_SESSION, not {root.get('cadence')}")
    attached: list[tuple[str, str]] = []
    once: list[str] = []
    landed: list[Landed] = []
    ok = False
    try:
        for step in root["steps"]:
            kind = step.get("_type")
            if kind == "statement":
                send(connection, from_plan(step["sql"]))
            elif kind == "attach":
                held, as_, reach = step["held"], step["as"], step["reach"]
                if reach not in ("CONNECTION", "DATABASE"):
                    raise LoadRefused(f"an attached value's reach is CONNECTION or DATABASE, not {reach}")
                value = None if values is None else values(held)
                if value is None:
                    raise LoadRefused(f"'{held}' is not a value this host holds: nothing is attached as {as_}")
                connection.register(as_, value)
                if reach == "CONNECTION":
                    attached.append((held, as_))
                else:
                    once.append(as_)
            elif kind == "stream":
                landed.append(_stream(root, step, connection, planes))
            else:
                raise LoadRefused(f"a host's load step is a statement, an attached value or a stream, not a {kind}")
        ok = True
    finally:
        # a value attached for the load alone is let go when it ends; a load that failed leaves nothing attached
        for as_ in [*once, *([] if ok else [a for _, a in attached])]:
            connection.unregister(as_)
    return HostLoad(tuple(attached), tuple(landed))


def _stream(root: dict[str, Any], step: dict[str, Any], connection: Any, planes: Mapping[str, Any] | None) -> Landed:
    """One stream step (PlanJson's ``stream``): in ONE transaction, its statements the plan's -- its ``prepare`` (the
    schema made, the table there before dropped), the plane's answer read into the table by the database's own Arrow
    import (its chunks one Arrow stream, read once, never held whole), then the database's ``count`` of what landed --
    committed only when the stream completed (the plane's done step heard, every chunk it names read) and the count is
    the plane's own for its answer; else rolled back, nothing left, and refused by name. No hash (the orchestrator,
    2026-11-12): a snap has no content known at planning; a stream cut short is the count's and the done step's to tell."""
    import pyarrow as pa
    import pyarrow.ipc

    schema, table = step["schema"], step["table"]
    into = table if schema is None else f"{schema}.{table}"
    if planes is None:
        raise LoadRefused(
            f"the load {root['identity']} streams the remote plane '{step['plane']}' into {into}, and this "
            "host streams no plane's rows into its database"
        )
    plane = planes.get(step["plane"])
    if plane is None:
        raise LoadRefused(f"'{step['plane']}' is not a remote plane this host holds: nothing is streamed into {into}")
    if not all(_PLAIN.match(n) for n in (table, *(() if schema is None else (schema,)))):
        raise LoadRefused(f"a stream lands in a table this host names plainly (letters, digits, '_'), not {into}")
    receipt: dict[str, Any] = {}
    for sql in all_from_plan(step["transaction"]["begin"]):
        send(connection, sql)
    # everything after the begin is under the rollback below (the C5 follow-up, 2026-11-15: until then the plane's
    # statement was read and its chunks asked for before the try, so a plane failing at once left the transaction open)
    chunks: Iterator[bytes] | None = None
    try:
        chunks = iter(plane.arrow_chunks(from_plan(step["sql"]), receipt.update))
        for sql in all_from_plan(step["prepare"]):
            send(connection, sql)
        first = next(chunks, None)
        if first is None:
            raise LoadRefused(f"no data came back from '{step['plane']}' to load into {into}, not even its columns")
        head = pyarrow.ipc.open_stream(first)

        def pulled() -> Iterator[Any]:
            yield from head
            for chunk in chunks:
                yield from pyarrow.ipc.open_stream(chunk)

        # DuckDB pulls the stream on a thread of its own (measured 2026-11-15, C5-P's A4: duckdb 1.5.5 and pyarrow 23.0.1,
        # every pull of a RecordBatchReader made from a Python generator on one foreign thread, 'Dummy-1', at 10 rows to
        # 12M and 1 to 16 threads), where this run's frame is not set: each pull -- the plane's next chunk, its HTTP --
        # runs in this run's context, so it is in this run there too
        context = contextvars.copy_context()
        pulling = pulled()

        def batches() -> Iterator[Any]:
            while True:
                try:
                    batch = context.run(next, pulling)
                except StopIteration:
                    return
                yield batch

        # the database's own Arrow import: the chunks read as one stream as the table is made, no statement spelled
        connection.import_stream(pa.RecordBatchReader.from_batches(head.schema, batches()), schema, table)
        if not receipt:
            raise LoadRefused(
                f"the stream from '{step['plane']}' ended before its plane said it was done: nothing of it "
                f"is kept in {into}"
            )
        expected = receipt.get("serverRows")
        if expected is None:
            raise LoadRefused(
                f"'{step['plane']}' did not count its answer, so a stream cut short could not be told: "
                f"nothing of it is kept in {into}"
            )
        # read whole, as every answer is (_planned.Result: DuckDB 2 holds the connection until it is)
        rows = send(connection, from_plan(step["count"])).fetchall()
        assert len(rows) == 1  # a count answers one row
        counted = int(rows[0][0])
        if counted != expected:
            raise LoadRefused(
                f"the stream from '{step['plane']}' landed {counted} rows in {into}, where its plane counted "
                f"{expected}: nothing of it is kept"
            )
        for sql in all_from_plan(step["transaction"]["commit"]):
            send(connection, sql)
        return Landed(step["plane"], schema, table, counted, dict(receipt))
    except BaseException as failure:
        # the database's own undo: the table made in the transaction goes with it, one there before is as it was; a
        # rollback that fails too is said with the failure, never swallowed (G7; the final audit, 2026-11-12)
        try:
            for sql in all_from_plan(step["transaction"]["rollback"]):
                send(connection, sql)
        except Exception as rollback:  # noqa: BLE001 -- whatever the rollback raises is said with the load's own failure
            raise LoadRefused(f"{failure} -- and rolling its transaction back failed: {rollback}") from failure
        raise
    finally:
        # a read that ended early lets its plane free the statement (the warehouse's: closed or cancelled)
        close = getattr(chunks, "close", None)
        if close is not None:
            close()


def run_statements(target: Database, planned: Sequence[PlannedSql], what: str) -> None:
    """The planner's statements run on ``target``, in order -- a session's setup, a host's operations -- a run that
    ``what`` names."""
    with in_run(what):
        for sql in planned:
            send(target, sql)


# a catalog is attached to a database, which several sessions may share: one at a time looks for it and signs in
_SIGNING_IN = threading.Lock()


@runs("a session's sign-in to a catalog")
def sign_in(
    target: Database,
    catalog: Mapping[str, Any],
    attached: PlannedSql,
    who: Callable[[], Mapping[str, str]],
    signed_in: dict[str, Mapping[str, str]] | None,
) -> None:
    """``target`` signed in to ``catalog``, as a plan names it, by the statements it has for that and the id and the secret
    that ``who`` answers; as it is where ``attached``, the planner's question, finds it signed in already. Refused where it
    has something else by the catalog's name, or, on a file of lite's own opening, was signed in with another id or secret.
    ``signed_in``: the id and the secret by each catalog on such a file; None on a connection of the caller's."""
    # DuckDB finds what is attached by its name in any case
    name, at = catalog["name"].lower(), (catalog["warehouse"], catalog["uri"].rstrip("/"))
    with _SIGNING_IN:
        for held, kind, warehouse, uri in send(target, attached).fetchall():
            if held.lower() != name:
                continue
            if (kind, warehouse, (uri or "").rstrip("/")) != ("iceberg", *at):
                raise ValueError(
                    f"this DuckDB connection has something else attached as {catalog['name']} than the model's catalog,"
                    f" {catalog['warehouse']} at {catalog['uri']}"
                )
            if signed_in is not None and signed_in.get(name) != who():
                raise ValueError(
                    f"this DuckDB file is signed in to {catalog['name']} already, and not by lite with the id and the secret"
                    f" that connection '{catalog['connection']}' names: run this when what is running on the file has ended,"
                    " or on a connection of your own (opens=)"
                )
            return
        # a token is a page's way in
        way = next(way for way in catalog["signsIn"] if "token" not in way["values"])
        values = who()
        send(target, from_plan(way["statement"]), [values[value] for value in way["values"]])
        send(target, from_plan(catalog["attach"]))
        if signed_in is not None:
            signed_in[name] = values


def ask(target: Database, sql: PlannedSql, what: str) -> list[tuple[Any, ...]]:
    """A question's rows (a catalog's, a count): the planner's one statement run on ``target``, a run that ``what``
    names."""
    with in_run(what):
        return send(target, sql).fetchall()


@runs("a project's database")
def open_project(connection: Database, statements: Mapping[str, Any], setup: Sequence[PlannedSql]) -> Database:
    """A project's database made and filled on ``connection`` from the planner's answer (``compiler.project_data``):
    ``open`` run, a cursor of its own set up as every connection Python plans for is (``setup``, then ``use``), and its
    rows the plan's load (``run_load``, B3). One that fails leaves nothing behind -- the cursor closed, the database
    dropped by the answer's own ``close`` -- and raises."""
    cursor = None
    try:
        for sql in statements["open"]:
            send(connection, sql)
        cursor = connection.cursor()
        # a cursor's session is its own: set up as every connection Python plans for is (frames.py)
        for sql in [*setup, *statements["use"]]:
            send(cursor, sql)
        opened = cursor
        # its rows: the plan's load (B3)
        run_load(statements["load"], lambda sql: send(opened, sql))
    except Exception:
        # a half-made database left behind would be found again by its name: drop it
        if cursor is not None:
            cursor.close()
        for sql in statements["close"]:
            send(connection, sql)
        raise
    return cursor
