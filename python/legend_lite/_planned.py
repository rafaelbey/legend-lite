"""THE ONE TEXT PYTHON'S HOST SENDS ITS DATABASE (the total wall's C3, 2026-11-12, the user's: "the hosts' separation
proven structurally"), the twin of engine-client's planned-sql.ts: a statement a PLAN carries, or one the PLANNER wrote
as its answer (a host operation's, a session's setup, a catalog's read, a project database's statements, a load's steps).

``PlannedSql`` is a ``str`` made in ONE place each, where a plan or a planner's answer is READ (``from_plan``'s callers:
compiler.py's readers, the load runners -- _runs.py's, projects.py's until C5-P -- and engine.py's execute plan); ``send`` -- every statement Python's host
runs on its database goes through it -- refuses any other text by name (``NotPlanned``). A ``str`` edited after it was
read (concatenated, stripped, formatted) is a plain ``str`` again, so an edited plan statement is refused too.

Two kinds of text reach ``send`` that no reader here made, each by name:
- DataCube's own code, hosted in V8 (``_headless``): the statements its plan runner and planner client hand to Python's
  database cross the bridge as text. They are ``PlannedSql`` on that side (engine-client's planned-sql.ts: DataCube's
  TypeScript sends nothing else), and are checked again here at the crossing alone, ``across_the_bridge``: each must be
  a statement the session's planner answered (:class:`Answered`, recorded as the headless engine answers each request), or
  it is refused by name (the orchestrator's ruling of 2026-11-12). The guard (python/tests/test_planned_guard.py) pins
  the crossing's callers.
- Nothing else: Python spells no SQL of its own.
"""

from __future__ import annotations

import json
import re
import tempfile
import warnings
import zlib
from collections import OrderedDict
from collections.abc import Callable, Container, Iterable, Mapping, Sequence
from concurrent.futures import ThreadPoolExecutor
from decimal import Decimal
from typing import Any, ClassVar

from ._raised import declare_sites, worded
from ._runframe import current_run


class PlannedSql(str):
    """A statement a plan carries or the planner wrote: the only text ``send`` runs."""

    __slots__ = ()


class NotPlanned(TypeError):
    """A text sent to a database that no plan carries: refused, never run."""


class PlanText(str):
    """A PLAN, AS THE PLANNER ANSWERED IT (PlanJson's text; the re-audit's M1, 2026-11-12: the runners took any dict, so a
    plan a host wrote ran, its statements typed as planned by the runner that read them). The hosts' runners
    (_runs.run_load, run_host_load, run_write -- projects.py's until C5-P) take this and no other; it is made where the compiler reads the planner's answer
    (:func:`plan_from_answer`, compiler.py), and it is text, so editing it makes a plain string again."""

    __slots__ = ()


def plan_from_answer(text: str) -> PlanText:
    """``text``, the plan the planner answered, as its answer was READ -- called by the compiler's readers alone (the
    guard, python/tests/test_planned_guard.py, holds it so)."""
    if type(text) is not str:
        raise TypeError(f"a planner's answer is text, not {type(text).__name__}")
    return PlanText(text)


def read_plan(plan: Any, where: str) -> dict:
    """``plan``'s JSON, if it is a plan the planner answered; else refused by name, ``where`` naming what was to run it."""
    if type(plan) is not PlanText:
        raise NotPlanned(
            f"not a plan the planner answered, so not run by {where}: a {type(plan).__name__} (a host runs only"
            " what the planner answered: _planned.py)"
        )
    return json.loads(plan)


def from_plan(text: str) -> PlannedSql:
    """``text`` as the plan or the planner's answer it was READ from carries it: called by the plan readers alone (the
    guard, tools/guards/PlannedSqlTest.java, holds it so). The text is never edited, only typed."""
    if not isinstance(text, str):
        raise NotPlanned(f"a plan's statement is text, not {type(text).__name__}")
    return text if isinstance(text, PlannedSql) else PlannedSql(text)


def all_from_plan(texts: Iterable[str]) -> list[PlannedSql]:
    """Each of ``texts``, as :func:`from_plan` types one."""
    return [from_plan(t) for t in texts]


def across_the_bridge(text: str, what: str, answered: Container[str]) -> PlannedSql:
    """A statement DataCube's hosted code hands Python's database (``what`` names the call): a PlannedSql on its side
    (planned-sql.ts), text on the bridge -- typed again here only if the session's planner answered it (``answered``:
    the statements its answers carried, :class:`Answered`); any other text is refused by name, never sent. Its callers
    are pinned by the guard (python/tests/test_planned_guard.py, BRIDGE)."""
    if not isinstance(text, str):
        raise NotPlanned(f"{what}: a statement is text, not {type(text).__name__}")
    if text not in answered:
        shown = text if len(text) <= 120 else text[:117] + "..."
        raise NotPlanned(
            f"{what}: not a statement this session's planner answered, so not sent: {shown!r} (a host sends "
            "only what a plan carries or the planner wrote: _planned.py)"
        )
    return PlannedSql(text)


class Answered:
    """THE STATEMENTS A SESSION'S PLANNER ANSWERED: what DataCube's hosted code may hand Python's database
    (:func:`across_the_bridge`; 2026-11-12, the C checkpoint's code audit SHOULD-FIX 6: until then every string of every
    answer, an HTTP body of any status, a label and a folded constant among them, kept for ever). Kept from an answer
    that succeeded (its ``OK`` tag) and read by its request's kind -- only the fields its TypeScript reader types as a
    plan's statement (datacube/src/lite-planner.ts, each ``fromPlan``): a text plan's ``sql``; a catalog's read; a
    session's setup; a host's operations; a project database's statements and its load; and, of a plan, each statement
    its steps carry -- a statement's text, a load step's, a delivery's, a session's, a stream's, the read-back's, a
    load's statements blobs -- never its typed tree, a label or a value its slots bind. A statement of per-key regions (a
    dynamic pivot's body) is kept as its regions: the text sent is that body written for some number of keys, exactly
    as the runner writes it (plan-runner.ts ``expandKeyed``, the charter's A3(a)), never a text the planner wrote whole.
    Bounded: the most recent :data:`CAPACITY` statements and :data:`KEYED_CAPACITY` keyed bodies, each refreshed when
    read; an older one is asked of the planner again, as the query that needs it is -- and never fewer than one answer
    carries (the C final audit's NOTE, 2026-11-12: an answer of more than CAPACITY statements evicted its own first ones
    before any was sent), so the newest answer is always kept whole. Not kept, being no statement this database runs (the
    audit's H3): a stream step's ``sql``, the REMOTE plane's statement, which this database never runs; an update step's
    ``count``, the name of a value a later step binds."""

    CAPACITY = 4096
    KEYED_CAPACITY = 256
    # an answer whose statements DataCube's code hands the database, by the request's kind
    PLANS = frozenset({"fileLoad", "remoteMount", "snapStream", "snapCopy", "outputPlan", "synthesize"})
    # lite's query/plan, over a model given and over one held: its plan is ``{"plan": <PlanJson>}`` (lite API v1, the
    # host train, 2026-11-17)
    QUERY_PLANS = frozenset({"queryPlan", "queryPlanHeld"})
    # a plan's fields that hold a statement or a list of them (PlanJson's spellings)
    _STATEMENT_FIELDS = frozenset(
        {
            "statement",
            "sql",
            "statements",
            "after",
            "session",
            "read",
            "reset",
            "prepare",
            "count",
            "begin",
            "commit",
            "rollback",
        }
    )

    # per step kind, the fields that hold no statement of this database's (H3)
    _NOT_HERE: ClassVar[dict] = {"stream": frozenset({"sql"}), "update": frozenset({"count"})}

    def __init__(self) -> None:
        self._texts: OrderedDict[str, None] = OrderedDict()
        self._keyed: OrderedDict[str, tuple[dict, ...]] = OrderedDict()
        # what the answer being recorded carries: never evicted by its own size (the NOTE)
        self._this: set[str] = set()
        self._this_keyed: set[str] = set()

    def record(self, kind: str, answer: str) -> None:
        """The statements the planner's ``answer`` to a request of ``kind`` carries, kept; a refusal carries none."""
        tag, _, payload = answer.partition("\n")
        if tag != "OK":
            return
        self._this, self._this_keyed = set(), set()
        try:
            self._record(kind, payload)
        finally:
            # the oldest let go, never below what this answer carries: an answer is kept whole (each of its statements
            # moved to the newest end as it was kept)
            while len(self._texts) > max(self.CAPACITY, len(self._this)):
                self._texts.popitem(last=False)
            while len(self._keyed) > max(self.KEYED_CAPACITY, len(self._this_keyed)):
                self._keyed.popitem(last=False)

    def refusal(self, asked: dict) -> str | None:
        """Why a request the hosted code makes of the planner is refused, or None: a host operation takes NO SQL (the
        final audit's item 1, 2026-11-12, the user's ruling: no planner door takes SQL but the playground's; until then
        the re-audit's S3 let one carry a text this session's planner had answered) -- a source ``query``, a
        ``selectList``, a ``replacing`` expression, each refused by name here, the planner never asked (the platform
        refuses each too: HostOperationsJson)."""
        if asked.get("kind") != "hostOperations":
            return None
        operations = asked.get("operations")
        for op in json.loads(operations) if isinstance(operations, str) else []:
            source = op.get("from") if isinstance(op, dict) else None
            keys = ["query"] if isinstance(source, dict) and "query" in source else []
            keys += [k for k in ("selectList", "replacing") if isinstance(op, dict) and k in op]
            if keys:
                return (
                    f"a host operation ({op.get('op')}) takes no SQL, and its {keys[0]} is SQL: a query is planned from"
                    " its pull, a copy's conversions are the platform's from its columns' catalog (convert)"
                    " (_planned.py Answered.refusal)"
                )
        return None

    def _record(self, kind: str, payload: str) -> None:
        if kind == "catalogColumnsSql":
            self._add(payload)
        elif kind == "sessionSetup":
            self._all(json.loads(payload))
        elif kind == "hostOperations":
            for statements in json.loads(payload):
                self._all(statements)
        elif kind == "projectData":
            database = json.loads(payload)
            for step in ("open", "use", "close"):
                self._all(database[step])
            if database.get("load") is not None:
                self._plan(database["load"])
        elif kind in self.QUERY_PLANS:
            plan = json.loads(payload)["plan"]
            # the raises its statement can send, worded by the planner (_raised.declare_sites; phase D's option (D))
            declare_sites(plan, f"a {kind} answer")
            self._plan(plan)
        elif kind in self.PLANS:
            plan = json.loads(payload)
            declare_sites(plan, f"a {kind} answer")
            self._plan(plan)

    def __contains__(self, text: object) -> bool:
        if not isinstance(text, str):
            return False
        if text in self._texts:
            self._texts.move_to_end(text)
            return True
        for body, regions in self._keyed.items():
            if _written_for_keys(body, regions, text):
                self._keyed.move_to_end(body)
                return True
        return False

    def __len__(self) -> int:
        return len(self._texts) + len(self._keyed)

    def statements(self) -> tuple[str, ...]:
        """The statements kept whole, oldest first (a keyed body is kept as its regions, not among them)."""
        return tuple(self._texts)

    def _add(self, text: object) -> None:
        if not isinstance(text, str):
            raise ValueError(f"a planner's statement is text, not {type(text).__name__}")  # noqa: TRY004 -- ValueError is this API's one refusal of a value, its type included
        self._this.add(text)
        self._texts[text] = None
        self._texts.move_to_end(text)

    def _all(self, texts: object) -> None:
        if not isinstance(texts, list):
            raise ValueError(f"a planner's statements are a list, not {type(texts).__name__}")  # noqa: TRY004 -- ValueError is this API's one refusal of a value, its type included
        for text in texts:
            self._add(text)

    def _plan(self, node: object) -> None:
        """Each statement a plan's JSON carries (PlanJson's fields), its typed tree and its slots' values passed over."""
        if isinstance(node, list):
            for item in node:
                self._plan(item)
            return
        if not isinstance(node, dict):
            return
        regions = node.get("regions")
        if isinstance(node.get("statement"), str) and regions:
            self._this_keyed.add(node["statement"])
            self._keyed[node["statement"]] = tuple(regions)
            self._keyed.move_to_end(node["statement"])
        if "steps" in node and isinstance(node.get("content"), dict):
            # a load's bundle: each statements blob its steps read, by digest (DataRef.Statements: a JSON list)
            for blob in node["content"].values():
                self._all(json.loads(blob))
        not_here = self._NOT_HERE.get(node.get("_type"), frozenset())
        for key, value in node.items():
            if key in ("tree", "content", "regions") or key in not_here:
                continue
            if key in self._STATEMENT_FIELDS and isinstance(value, str):
                if not (key == "statement" and regions):
                    self._add(value)
            elif key in self._STATEMENT_FIELDS and isinstance(value, list) and all(isinstance(v, str) for v in value):
                self._all(value)
            else:
                self._plan(value)


def _written_for_keys(body: str, regions: tuple[dict, ...], text: str) -> bool:
    """Whether ``text`` is the keyed ``body`` written for some number of keys, as the runner writes it (plan-runner.ts
    ``expandKeyed``: the text outside the regions as it is; each region once per key, ``lead`` before the first copy,
    ``separator`` between copies, the key's position at each counter; ``empty`` for no key). The keys' cells are bound
    values, never written: the text depends on how many keys there are alone."""
    n = 0
    while True:
        written = keyed_text(body, regions, n)
        if written is not None and written == text:
            return True
        if n > 0 and (written is None or len(written) > len(text) or written == keyed_text(body, regions, n - 1)):
            return False
        if n > len(text):
            return False
        n += 1


def keyed_text(body: str, regions: Sequence[dict], n: int) -> str | None:
    """``body`` written for ``n`` keys, as the plan's one allowed edit at run has it (the charter's A3(a)): the text outside
    its ``regions`` as it is, each region once a key; None where it has no form without a key and there is none."""
    # a plan counts a text's places as Java has them, two for a character that Python has as one
    raw = None if body.isascii() else body.encode("utf-16-le")

    def cut(start: int, end: int) -> str:
        return body[start:end] if raw is None else raw[2 * start : 2 * end].decode("utf-16-le")

    out = []
    at = 0
    for r in regions:
        out.append(cut(at, r["start"]))
        if n == 0:
            if r.get("empty") is None:
                return None
            out.append(r["empty"])
        else:
            out.append(r["lead"])
            for k in range(n):
                if k > 0:
                    out.append(r["separator"])
                cursor = r["start"]
                for counter in r["counters"]:
                    out.append(cut(cursor, counter) + str(k))
                    cursor = counter
                out.append(cut(cursor, r["end"]))
        at = r["end"]
    out.append(cut(at, len(body) if raw is None else len(raw) // 2))
    return "".join(out)


def require(statement: Any, where: str) -> PlannedSql:
    """``statement`` if it is a plan's; else refused by name, ``where`` saying what it was about to be sent to. The type
    exactly (2026-11-12, the re-audit's S4: an isinstance check passed a str subclass whose ``__class__`` claimed to be
    PlannedSql)."""
    if type(statement) is PlannedSql:
        return statement
    shown = statement if isinstance(statement, str) else type(statement).__name__
    if isinstance(shown, str) and len(shown) > 120:
        shown = shown[:117] + "..."
    raise NotPlanned(
        f"not a plan's statement, so not sent to {where}: {shown!r} (a host sends only what a plan "
        "carries or the planner wrote: _planned.py)"
    )


_PLAIN_NAME = re.compile(r"[A-Za-z_][A-Za-z0-9_]*")

# DuckDB 2's advice on its DB-API's Arrow output, which Result.to_arrow_table reads (duckdb-python 2.0: "Arrow output
# on a DB-API result makes an extra copy of the rows, use con.sql(query).to_arrow_table() instead."): kept from the
# person using legend-lite, who cannot act on it, for this module's own reads alone. A statement runs here through
# execute, its failure raised as it is sent, which a read's transaction is kept by (_reads.Reading); DuckDB's relations
# run a statement as it is read, and moving to them is a change of its own (docs/designs/2026-12-20-duckdb-2.md). The
# copy costs less than DuckDB 1.5's own Arrow output did (3.3M rows: 53 ms on 2.0.1, 175 ms on 1.5.4, measured
# 2026-12-20).
DUCKDB_COPY_ADVICE = "Arrow output on a DB-API result makes an extra copy of the rows"
warnings.filterwarnings(
    "ignore", message=re.escape(DUCKDB_COPY_ADVICE), category=UserWarning, module=r"legend_lite\._planned\Z"
)


class Result:
    """A statement's answer as the host reads it: its rows, its Arrow table, its columns' description -- never the
    connection DuckDB answers with, which runs any text (``execute`` returns it). Read to its end: DuckDB 2 holds the
    connection while an answer is unfinished, and refuses other work on it (a ``register`` among them) until a fetch
    returns no rows, so the host reads each answer whole (``fetchall``, ``to_arrow_table``, ``df``)."""

    __slots__ = ("_answer", "_sites", "_statement")

    def __init__(self, answer: Any, statement: str, sites: list[dict[str, Any]] | None = None) -> None:
        self._answer = answer
        # the text sent: a token its raise fires is read through the sites declared for it (_raised.py; phase D's
        # Phase 2, 2026-11-16), or those its plan was sent with
        self._statement = statement
        self._sites = sites

    @property
    def description(self) -> Any:
        return self._answer.description

    def _read(self, read: Any, *args: Any) -> Any:
        """``read`` of the answer, a product raise it fires worded (``_raised.worded``; #104's M2(b)): DuckDB raises a
        statement's error at its fetch where its answer is large (a raise on the last of a million rows fires at
        ``fetchall``, measured on duckdb 1.5.5), so the words are the same whether it fires at the send or here."""
        failure: BaseException | None = None
        try:
            return read(*args)
        except Exception as e:
            failure = worded(e, self._statement, self._sites)
            if failure is None:
                raise
        raise failure

    def fetchall(self) -> list[tuple[Any, ...]]:
        return self._read(self._answer.fetchall)

    def fetchone(self) -> tuple[Any, ...] | None:
        return self._read(self._answer.fetchone)

    def fetchmany(self, size: int = 1) -> list[tuple[Any, ...]]:
        return self._read(self._answer.fetchmany, size)

    def to_arrow_table(self) -> Any:
        return self._read(self._answer.to_arrow_table)

    def df(self) -> Any:
        return self._read(self._answer.df)


class Database:
    """THE HOST'S DATABASE, as Python's modules hold it (2026-11-12, the C checkpoint's second audit: DuckDB's own ways to
    run text or load data -- ``sql``, ``query``, ``read_csv``, ``from_arrow(...).create`` -- passed both the one send and
    the guard, one live in a planned stream step). A duckdb-python connection, or a cursor of one, behind :func:`send`
    and the few acts that are no statement: a session of its own (``cursor``), a transaction's bounds, a value attached
    by name (``register``, ``unregister``), a planned stream step's own Arrow import (``import_stream``), ``close``.
    Nothing else of DuckDB's is reachable through it, so a module holds no way to send what no plan carries. Made by
    :func:`connect`, or over a connection a person handed the host (Frames(connection=...): theirs to keep). A session on a
    Postgres server is :class:`Postgres`."""

    __slots__ = ("_began", "_con")

    # how a load's file reaches this database (PlanJson's deliveries): it reads the file by its path, or is sent its bytes,
    # or reads it where it is
    deliveries: ClassVar[tuple[str, ...]] = ("reads",)
    # how many files of at most `small` bytes it is sent at a time
    at_once: ClassVar[int] = 1
    small: ClassVar[int] = 0

    # whether its driver is handed each value of a statement once, by its number, and not one for every ``?``
    numbered: ClassVar[bool] = False

    def __init__(self, connection: Any) -> None:
        if isinstance(connection, (Database, Result)):
            raise TypeError("a Database holds a driver's connection, not another wrapper")
        self._con = connection
        # whether a transaction this Database began is still open (its own begin, not yet committed or rolled back):
        # what a read's end rolls back, and nothing else (the C5 follow-up, 2026-11-15)
        self._began = False

    @property
    def began(self) -> bool:
        """Whether a transaction begun by ``begin`` is open, not yet ended by ``commit`` or ``rollback``."""
        return self._began

    def cursor(self) -> Database:
        """A session of its own over the same database (a cursor's settings are its own)."""
        return Database(self._con.cursor())

    # a transaction's bounds are RUN ACTS (C5-P, 2026-11-15, the orchestrator's A3, as Java's session holds them): each
    # refused by name outside a run, as the one send is
    def begin(self) -> None:
        _framed("a transaction begun")
        self._con.begin()
        self._began = True

    def commit(self) -> None:
        _framed("a transaction committed")
        try:
            self._con.commit()
        finally:
            self._began = False

    def rollback(self) -> None:
        _framed("a transaction rolled back")
        try:
            self._con.rollback()
        finally:
            self._began = False

    def snapshot(self, asked: str) -> None:
        """What this session reads from here on, read as of one moment, where a plan has ``asked`` for that and as it says; to
        its end, which gives it up."""
        if asked != "TRANSACTION":
            raise NotPlanned(f"a DuckDB session reads as of one moment in a transaction, and the plan asks for {asked}")
        self.begin()

    def close(self) -> None:
        self._con.close()

    def register(self, name: str, value: Any) -> None:
        """A value the host holds (a frame, an Arrow table) attached by ``name``, as a plan's attach step names it."""
        self._con.register(name, value)

    def unregister(self, name: str) -> None:
        self._con.unregister(name)

    def import_stream(self, reader: Any, schema: str | None, table: str) -> None:
        """A planned stream step's landing (PlanJson ``stream``): ``reader``'s Arrow batches made into the step's table
        by the database's own Arrow import -- no statement spelled, the names the plan's, each plain or refused."""
        for name in (table, *(() if schema is None else (schema,))):
            if not _PLAIN_NAME.fullmatch(name):
                raise NotPlanned(f"a stream lands in a table named plainly (letters, digits, '_'), not {name!r}")
        # a run act, as a transaction's bounds are (C5-P's audit S3, 2026-11-15)
        _framed("a stream landed")
        self._con.from_arrow(reader).create(table if schema is None else f"{schema}.{table}")

    def copy_in(self, statement: Any, ref: Mapping[str, Any], path: str) -> None:
        """The file ``ref``, held at ``path``, sent as ``statement`` says, a plan's own: a database's on another machine."""
        raise NotPlanned(f"this database reads the file '{ref['name']}' by its path: none of its bytes are sent")

    def _send_planned(
        self, sql: PlannedSql, params: Sequence[Any] | None, sites: list[dict[str, Any]] | None = None
    ) -> Result:
        # the one send's own check, here too (the re-audit's M2, 2026-11-12: this, `_run` until then, sent whatever it
        # was handed, and the guard refused no call of it -- it refuses any reference to it outside this module now)
        sql = require(sql, "the database")
        failure: BaseException | None = None
        try:
            return Result(self._run_planned(sql, params), sql, sites)
        except Exception as e:
            # a product raise in the database's words, worded as Java's runner words it (_raised.py; #104's M2(b))
            failure = worded(e, sql, sites)
            if failure is None:
                raise
        raise failure

    def _run_planned(self, sql: PlannedSql, params: Sequence[Any] | None) -> Any:
        return self._con.execute(sql, [_of_its_type(v) for v in params]) if params else self._con.execute(sql)


def _of_its_type(value: Any) -> Any:
    """``value`` as DuckDB's driver is handed it, a number with the type that Java's runner gives it. A small whole one has 64
    bits: the driver makes it one of 32, and what a query computes with it may not fit in those. A decimal has a digit before
    its point, where there is room for one: DuckDB writes 0.10 of a type that has none as .10. One of more digits than DuckDB
    holds is refused, where the driver makes it a float."""
    import duckdb

    if type(value) is int:
        return duckdb.LongValue(value)
    if not isinstance(value, Decimal):
        return value
    text = f"{value:f}"
    scale = len(text.partition(".")[2])
    digits = max(len(text.lstrip("-").replace(".", "").lstrip("0")), scale)
    if digits > 38:
        raise ValueError(f"the decimal {text} has {digits} digits; DuckDB's DECIMAL holds 38")
    return duckdb.Value(text, duckdb.decimal_type(min(max(digits, scale + 1), 38), scale))


class _NoRows:
    """What a statement that answers no rows is read as."""

    description = None

    @staticmethod
    def fetchall() -> list[tuple[Any, ...]]:
        return []


class NoNumber:
    """What is handed over for a Number that is not there, where its driver says each one's type."""


class Postgres(Database):
    """A session of a deployment's command, or of a query, on a Postgres server: a psycopg connection its caller opened, as
    whoever runs it. Its transaction is the driver's own, begun with the first statement, and a file's bytes follow the
    statement that takes them."""

    __slots__ = ()

    deliveries: ClassVar[tuple[str, ...]] = ("copies",)
    numbered: ClassVar[bool] = True

    def __init__(self, connection: Any) -> None:
        from psycopg import IsolationLevel

        super().__init__(connection)
        connection.autocommit = False
        # a load that waited for another reads what that one left, which a stricter level's one snapshot hides
        connection.isolation_level = IsolationLevel.READ_COMMITTED

    def begin(self) -> None:
        # the driver begins one with the next statement
        _framed("a transaction begun")
        self._began = True

    def snapshot(self, asked: str) -> None:
        from psycopg import IsolationLevel

        if asked != "REPEATABLE_READ":
            raise NotPlanned(
                f"a Postgres session reads as of one moment at REPEATABLE READ, and the plan asks for {asked}"
            )
        self._con.isolation_level = IsolationLevel.REPEATABLE_READ

    def _run_planned(self, sql: PlannedSql, params: Sequence[Any] | None) -> Any:
        from psycopg.adapt import Dumper
        from psycopg.rows import tuple_row
        from psycopg.types.numeric import Int8
        from psycopg.types.string import TextLoader

        class OfNoNumber(Dumper):
            """A null that says it is a number's: Postgres does not take one of no type everywhere."""

            oid = self._con.adapters.types["numeric"].oid

            def dump(self, _: NoNumber) -> None:
                return None

        if params:
            # a small whole number as one of 64 bits, as DuckDB's
            params = [Int8(v) if type(v) is int else v for v in params]
            try:
                from psycopg import RawCursor
            except ImportError as e:
                raise ImportError(
                    "a value is handed to Postgres by psycopg's version 3.2 or later: pip install 'psycopg>=3.2'"
                ) from e
            cursor = RawCursor(self._con, row_factory=tuple_row)
            cursor.adapters.register_dumper(NoNumber, OfNoNumber)
        else:
            cursor = self._con.cursor(row_factory=tuple_row)
        # a document is its text, as on every other database, whatever the connection makes of one
        for document in ("json", "jsonb"):
            cursor.adapters.register_loader(document, TextLoader)
        cursor.execute(sql, params or None)
        return cursor if cursor.description is not None else _NoRows()

    def copy_in(self, statement: Any, ref: Mapping[str, Any], path: str) -> None:
        """The file sent as it is after ``statement``, a plan's ``COPY ... FROM STDIN``."""
        sql = require(statement, "the database")
        _framed("a file sent")
        with open(path, "rb") as file, self._con.cursor() as cursor, cursor.copy(sql) as copy:
            while part := file.read(1 << 16):
                copy.write(part)


# what Snowflake puts before the words of a statement that failed in a script, or in one that a script runs
_CALLED = re.compile(r"^(?:Uncaught exception of type 'STATEMENT_ERROR' on line \d+ at position \d+ : )+")


class SnowflakeRefused(RuntimeError):
    """What Snowflake refuses a statement with, in its own words, and its number of it; the connector's error is its cause."""

    def __init__(self, words: str, errno: int | None = None) -> None:
        super().__init__(words)
        self.errno = errno


class Snowflake(Database):
    """A session of a deployment's command, or of a query, on a Snowflake account: a connection of Snowflake's own connector,
    which its caller opened, as whoever runs it. The transaction is the plan's own, inside its text, and a file's bytes go to
    the stage its plan names, a large CSV file in parts, several at a time: a warehouse reads as many files at once as it has
    processors. ``cut``: where a file is cut, given its format and its path (``compiler.file_parts``)."""

    __slots__ = ("_cut",)

    deliveries: ClassVar[tuple[str, ...]] = ("copies", "located")
    at_once = 8
    # a file of so many bytes is not cut (CsvParts)
    small = 16_000_000

    def __init__(
        self, connection: Any, cut: Callable[[Mapping[str, Any], str], tuple[int, list[tuple[int, int, int]]]]
    ) -> None:
        super().__init__(connection)
        self._cut = cut

    def begin(self) -> None:
        _framed("a transaction begun")

    def commit(self) -> None:
        _framed("a transaction committed")

    def rollback(self) -> None:
        _framed("a transaction rolled back")

    def snapshot(self, asked: str) -> None:
        if asked != "NONE":
            raise NotPlanned(f"two queries on Snowflake read as of no one moment, and the plan asks for {asked}")

    def _run_planned(self, sql: PlannedSql, params: Sequence[Any] | None) -> Any:
        from snowflake.connector import Error
        from snowflake.connector.cursor import SnowflakeCursor  # where every version of it has the name

        if params:
            if not hasattr(type(self._con), "paramstyle"):
                raise ImportError(
                    "a value is handed to Snowflake by its connector's version 5 or later:"
                    " pip install 'snowflake-connector-python>=5'"
                )
            # each handed over beside the statement, and not written into it
            self._con.paramstyle = "qmark"
        cursor = self._con.cursor(SnowflakeCursor)
        try:
            cursor.execute(sql, *([params] if params else []))
        except Error as refused:
            raise SnowflakeRefused(_CALLED.sub("", refused.raw_msg or ""), refused.errno) from refused
        return cursor

    def copy_in(self, statement: Any, ref: Mapping[str, Any], path: str) -> None:
        """The file sent to the stage that ``statement`` is, a CSV file compressed as the plan says the stage holds one, any
        other as it is. Each part is named by the file and by the line it comes after, from which its load tells the line of
        one it refuses."""
        stage = require(statement, "the database")
        _framed("a file sent")
        if not hasattr(self._con.cursor(), "upload_stream"):
            raise ImportError(
                "a file is sent to Snowflake by its connector's version 5.3 or later:"
                " pip install 'snowflake-connector-python>=5.3'"
            )
        name = re.sub(r"[^A-Za-z0-9._-]", "_", ref["name"])
        if ref["format"]["_type"] != "csv":
            with open(path, "rb") as whole:
                self._con.cursor().upload_stream(whole, f"{stage}/{name}")
            return
        top, parts = self._cut(ref["format"], path)
        with ThreadPoolExecutor(self.at_once) as threads:
            sent = []
            for start, stop, after in parts:
                to = f"{stage}/{name}-after-line-{after}" if after else f"{stage}/{name}"
                sent.append(threads.submit(self._send_part, to, path, top if start else 0, start, stop))
            try:
                for part in sent:
                    part.result()
            except BaseException:
                threads.shutdown(wait=False, cancel_futures=True)
                raise

    def _send_part(self, to: str, path: str, top: int, start: int, stop: int) -> None:
        """The file's first ``top`` bytes and those from ``start`` to ``stop``, compressed, as the stage's file ``to``."""
        deflate = zlib.compressobj(1)
        with open(path, "rb") as file, tempfile.SpooledTemporaryFile(1 << 26) as sent:
            sent.write(deflate.compress(file.read(top)))
            file.seek(start)
            while start < stop:
                read = file.read(min(1 << 20, stop - start))
                sent.write(deflate.compress(read))
                start += len(read)
            sent.write(deflate.flush())
            self._con.cursor().upload_stream(sent, to)


def connect(path: str | None = None, *, read_only: bool = False) -> Database:
    """A database of the host's own (duckdb-python's, in memory unless ``path``), held as a :class:`Database`, opened
    as the Java binding opens one (``DuckDatabase.FIXED_SETTINGS``): a new file, its own or one it attaches, is written
    in DuckDB 1's storage format (version 64, which legend-engine's DuckDB and a user's DuckDB 1 read; DuckDB 2.0.1's
    own, 69, no DuckDB 1 opens), kept for now as the user ruled (2026-12-20: "storage format is fine for now as short
    term"); and DuckDB 2.0.1's ``projection_pullup`` optimizer is off, which loses rows of a query lite writes (the
    user, 2026-12-20: "Use the flag for cypher since that is a bug"), set as the database opens: DuckDB holds it for
    the whole database (docs/designs/2026-12-20-duckdb-2.md, J). A connection a person hands :class:`Frames` keeps
    the settings they opened it with. ``read_only``: a file that is there, to be read alone."""
    import duckdb

    return Database(duckdb.connect(":memory:" if path is None else path, read_only=read_only, config=FIXED_SETTINGS))


FIXED_SETTINGS = {"storage_compatibility_version": "v0.10.2", "disabled_optimizers": "projection_pullup"}
"""The settings every database :func:`connect` opens carries: the Java binding's (``DuckDatabase.FIXED_SETTINGS``)."""


class Unframed(RuntimeError):
    """A plan's statement sent outside any run (``_runframe``): refused, never run."""


def _framed(act: str) -> None:
    """``act``, a run's act on the host's database (a transaction's bound), refused by name outside any run."""
    if current_run() is None:
        raise Unframed(
            f"{act} only inside a run (_runframe.runs, in_run): a transaction's bounds are the run side's (G4)"
        )


def send(
    target: Database,
    statement: Any,
    params: Sequence[Any] | None = None,
    sites: list[dict[str, Any]] | None = None,
) -> Result:
    """THE ONE SEND: ``statement`` run on ``target`` (the host's :class:`Database`, or a cursor of it), its ``?``s bound
    to ``params`` in order when there are any -- only if it is a plan's (:func:`require`), and only INSIDE A RUN (C5-P,
    2026-11-15: a frame wraps every send -- ``_runframe.runs``/``in_run``, set by the run side's own functions, _runs.py
    and _reads.py -- so a flow that sends is one the planner refuses, and one that plans sends nothing; until then a run
    frame wrapped some sends, and 12 senders, named in the run wall, sent outside one). ``sites``: what its raises mean
    in its own plan, for a text another plan means otherwise (two loads' check, each of its own dataset)."""
    if not isinstance(target, Database):
        raise NotPlanned(f"the one send runs on the host's Database, not on a {type(target).__name__}")
    sql = require(statement, "the database")
    if current_run() is None:
        raise Unframed(
            "a plan's statement is sent only inside a run (_runframe.runs, in_run): the run side sends it,"
            " handed what the planner answered (G4)"
        )
    return target._send_planned(sql, params, sites)
