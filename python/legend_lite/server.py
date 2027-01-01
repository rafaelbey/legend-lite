"""LITE'S SERVER, from Python (docs/designs/2026-12-26-query-from-anywhere.md): a query, a load, a refresh and a deploy asked
of it, which plans each and runs it in the database as the person who asks. With nothing but Python's own library: no
database's driver, and no compiler of this package's.

    import legend_lite as ll

    lite = ll.LiteServer("https://lite.example.com", signs_in=ticket)
    ll.run_query(model, "|#I{trades::Trades.TRADE}#->latest()", "trades::OnPostgres", server=lite)
    ll.load(model, "trades::OnPostgres", "trades::Trades", {"TRADE": "trades.csv"}, server=lite)

``ticket`` is the caller's own function. It answers the ``Authorization`` header of one request, which says who they are: a
Kerberos ticket for the server, which has to be handed on, made with python-gssapi, say:

    def ticket():
        to = gssapi.Name("HTTP@lite.example.com", gssapi.NameType.hostbased_service)
        flags = gssapi.RequirementFlag.mutual_authentication | gssapi.RequirementFlag.delegate_to_peer
        spnego = gssapi.OID.from_int_seq("1.3.6.1.5.5.2")
        asks = gssapi.SecurityContext(name=to, mech=spnego, flags=flags)
        return "Negotiate " + base64.b64encode(asks.step()).decode()

On Snowflake it runs as whoever a token of theirs says they are, which each request carries and the server keeps nowhere:

    lite = ll.LiteServer("https://lite.example.com", snowflake=lambda: ("PROGRAMMATIC_ACCESS_TOKEN", token))
"""

from __future__ import annotations

import datetime
import http.client
import os
import socket
import ssl
import urllib.error
import urllib.parse
import urllib.request
from collections.abc import Callable, Mapping
from decimal import Decimal
from pathlib import Path
from typing import IO, Any

from . import _json
from ._types import (
    is_any,
    is_date,
    is_date_time,
    is_decimal,
    is_float,
    is_model_type,
    is_number,
    is_strict_date,
    is_strict_time,
)
from .compiler import LegendError, Tree, on


class NoAnswer(OSError):
    """Lite's server was not reached, or its answer was cut short."""


class _Failed(LegendError):
    """A failure of the server's own, or of its way to its database: no refusal of what was asked."""


class _Heard(http.client.HTTPConnection):
    """A connection whose server may answer before it has read the whole of what it is sent, and stop reading: it refuses
    who asks, or a file larger than it takes. The answer is there to be read, though the sending fails."""

    def connect(self) -> None:
        super().connect()
        # a query may run long, so no time is set for its answer: a server that is gone is found by asking it is there
        self.sock.setsockopt(socket.SOL_SOCKET, socket.SO_KEEPALIVE, 1)
        if hasattr(socket, "TCP_KEEPIDLE"):
            self.sock.setsockopt(socket.IPPROTO_TCP, socket.TCP_KEEPIDLE, 60)

    def request(self, *args: Any, **more: Any) -> None:
        try:
            super().request(*args, **more)
        except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError, ssl.SSLEOFError):
            if self.sock is None:
                raise


class _HeardSecurely(_Heard, http.client.HTTPSConnection):
    pass


class _OverHttp(urllib.request.HTTPHandler):
    def http_open(self, req: urllib.request.Request) -> http.client.HTTPResponse:
        return self.do_open(_Heard, req)


class _OverHttps(urllib.request.HTTPSHandler):
    def https_open(self, req: urllib.request.Request) -> http.client.HTTPResponse:
        return self.do_open(_HeardSecurely, req)


class _NotFollowed(urllib.request.HTTPRedirectHandler):
    """A request that says who its sender is goes to the address they named and to no other."""

    def redirect_request(self, req: Any, fp: Any, code: Any, msg: Any, headers: Any, newurl: Any) -> None:
        return None


class LiteServer:
    """Lite's server at ``address``, its root (``https://lite.example.com``). ``signs_in`` answers a new ``Authorization``
    header for each request that opens a database: a Kerberos ticket is good once. ``snowflake`` answers the kind of a
    Snowflake token, ``OAUTH`` or ``PROGRAMMATIC_ACCESS_TOKEN``, and the token, for each query, and once for a command and
    the files it loads. Without them nobody is said to ask, which a database that opens as its caller refuses."""

    def __init__(
        self,
        address: str,
        *,
        signs_in: Callable[[], str] | None = None,
        snowflake: Callable[[], tuple[str, str]] | None = None,
    ) -> None:
        if not address.startswith(("https://", "http://")):
            raise ValueError(f"lite's server is named by its address, https://..., not {address!r}")
        self.address = address.rstrip("/")
        self._signs_in = signs_in
        at = urllib.parse.urlsplit(address)
        if snowflake is not None and at.scheme != "https" and at.hostname not in ("localhost", "127.0.0.1", "::1"):
            raise ValueError(f"a Snowflake token is not sent to {address!r}: another machine, and the way is not https")
        self._snowflake = snowflake
        self._opener = urllib.request.build_opener(_NotFollowed, _OverHttp, _OverHttps)

    def __repr__(self) -> str:
        return f"LiteServer({self.address!r})"

    def rows_of(
        self, model: str, query: str | Tree, runtime: str | None, params: Mapping[str, Any] | None = None
    ) -> list[dict[str, Any]]:
        """``run_query``'s rows (queries.py), run there."""
        tree = self._asked("query/parse", {"text": query}, None)["query"] if isinstance(query, str) else query
        asked = on({"model": model, "query": tree, "format": "json"}, runtime)
        answer = self._asked("query/run", asked | ({"params": params} if params else {}), self._token())
        columns = [(c["name"], _reader(c["type"])) for c in answer["columns"]]
        return [
            {name: None if cell is None else read(cell) for (name, read), cell in zip(columns, row, strict=True)}
            for row in answer["rows"]
        ]

    def rights(self, model: str, deployment: str) -> dict[str, Any]:
        """The rights that each account of ``deployment`` needs (deployment.py's ``rights``): ``{says, accounts}``."""
        return self._asked("deployment/rights", {"model": model, "deployment": deployment}, None)

    def rule_query(self, asked: Mapping[str, Any]) -> dict[str, Any]:
        """A data quality rule as a query for ``rows_of`` (rules.py): ``{query, runtime, rules, counts?}``."""
        return self._asked("rule/query", asked, None)

    def command(
        self, model: str, deployment: str, command: Mapping[str, Any], files: Mapping[str, Path]
    ) -> dict[str, Any]:
        """``command`` run there, each of the ``files`` it loads sent first by its SHA-256: ``{rows, next}``."""
        # one for them all: the server keeps a file for whoever holds the token that it came with
        token = self._token()
        for digest, path in files.items():
            try:
                with path.open("rb") as given:
                    self._send("PUT", f"deployment/files/{digest}", given, "application/octet-stream", token)
            except NoAnswer as lost:
                raise NoAnswer(
                    f"{path.name} was not sent, and nothing landed: {lost}. What refuses a file may close before its"
                    " answer is read: the file may be larger than it takes, or it does not know who asks"
                ) from lost
        try:
            return self._asked("deployment/run", {"model": model, "deployment": deployment, "command": command}, token)
        except (NoAnswer, _Failed) as lost:
            # a server that failed says nothing of the command: its database may have been lost as it landed
            raise NoAnswer(
                f"how the command ended is not known ({lost}): it may have landed. The same command again lands"
                " nothing twice"
            ) from lost

    def _token(self) -> dict[str, str]:
        """The person's Snowflake token, as a request that opens a database carries it."""
        if self._snowflake is None:
            return {}
        kind, token = self._snowflake()
        return {"X-Snowflake-Token": token, "X-Snowflake-Token-Type": kind}

    def _asked(self, operation: str, request: Mapping[str, Any], token: Mapping[str, str] | None) -> Any:
        body = _json.dumps(request).encode()
        text = self._send("POST", operation, body, "application/json", token).decode()
        try:
            answer = _json.loads(text)
        except ValueError:
            # a run that fails once its rows are on their way ends them with why, and never closes the answer
            _, ends, status = text.rpartition(',"status":')
            failed = _read(status) if ends else None
            if failed is not None and "error" in failed:
                raise _refusal(failed["error"]) from None
            raise NoAnswer(f"the answer of lite's server at {self.address} was cut short") from None
        return answer

    def _send(
        self, method: str, route: str, body: bytes | IO[bytes], kind: str, token: Mapping[str, str] | None
    ) -> bytes:
        """A request, which says who asks unless ``token`` is none: it opens no database then."""
        headers = {"Content-Type": kind}
        if not isinstance(body, bytes):
            headers["Content-Length"] = str(os.fstat(body.fileno()).st_size)
        request = urllib.request.Request(
            f"{self.address}/api/lite/v1/{route}", data=body, headers=headers, method=method
        )
        if token is not None:
            # not carried on by anything that follows this request
            if self._signs_in is not None:
                request.add_unredirected_header("Authorization", self._signs_in())
            for name, its in token.items():
                request.add_unredirected_header(name, its)
        try:
            with self._opener.open(request) as answer:
                try:
                    return answer.read()
                except http.client.IncompleteRead as cut:
                    return cut.partial
        except urllib.error.HTTPError as refused:
            if refused.code == http.HTTPStatus.REQUEST_ENTITY_TOO_LARGE:
                refused.close()
                what = "request" if isinstance(body, bytes) else "file"
                raise LegendError(
                    f"lite's server at {self.address} takes no {what} as large as this one:"
                    " its --max-body says how large one may be",
                    "request",
                ) from None
            with refused:
                said = _read(refused.read().decode(errors="replace"))
            if said is None or not isinstance(said.get("message"), str):
                raise NoAnswer(
                    f"lite's server at {self.address} answered {refused.code}, and not in its own words"
                ) from None
            refusal = _refusal(said)
            if refused.code >= http.HTTPStatus.INTERNAL_SERVER_ERROR and refusal.kind != "busy":
                raise _Failed(refusal.message, refusal.kind) from None
            raise refusal from None
        except (OSError, http.client.HTTPException) as e:
            raise NoAnswer(f"lite's server at {self.address} did not answer: {getattr(e, 'reason', e)}") from e


def _read(text: str) -> dict[str, Any] | None:
    try:
        said = _json.loads(text)
    except ValueError:
        return None
    return said if isinstance(said, dict) else None


def _refusal(said: Mapping[str, Any]) -> LegendError:
    return LegendError(said["message"], said.get("kind", ""), said.get("where"), said.get("raise"))


def _reader(column_type: str) -> Callable[[Any], Any]:
    """What makes a cell of ``column_type``, as the server writes one, the value a run on a connection answers."""
    if is_model_type(column_type):
        return lambda cell: cell
    if is_strict_time(column_type):
        return datetime.time.fromisoformat
    if is_float(column_type):
        return float
    if is_decimal(column_type):
        return Decimal
    if is_number(column_type):
        # a decimal is there as its text, and a float as a number with a point
        return lambda cell: Decimal(cell) if isinstance(cell, str) else cell if isinstance(cell, int) else float(cell)
    if is_strict_date(column_type) or is_date_time(column_type) or is_date(column_type):
        return _date
    if is_any(column_type):
        return lambda cell: _json.exactly(cell) if isinstance(cell, Decimal) else cell
    return lambda cell: cell


def _date(cell: str) -> datetime.date | str:
    """A day, or an instant in UTC, whose nine digits of a second Python keeps six of; a year or a month alone, its text."""
    if cell.count("-") < 2:
        return cell
    # a year before 1000 has the digits it has
    said = "0" * (4 - cell.index("-")) + cell.removesuffix("Z")
    return datetime.datetime.fromisoformat(said) if "T" in said else datetime.date.fromisoformat(said)
