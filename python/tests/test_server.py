"""Lite's server asked from Python (legend_lite/server.py): the values that every runner of a query answers alike, from the
server itself; and, from a stand-in for it, what is sent and what each answer of its means. A person's own rows, and a
load, a refresh and a deploy, are test_server_kerberos.py's."""

import contextlib
import http.server
import itertools
import json
import os
import re
import subprocess
import tempfile
import threading
import unittest
from pathlib import Path

from test_queries import RUNTIME, TYPED, TheValues

import legend_lite as ll
from legend_lite import server


@contextlib.contextmanager
def lites_server():
    """The shipped server on a free port, stopped at the end."""
    runfiles = os.environ.get("RUNFILES_DIR") or os.environ["TEST_SRCDIR"]
    with tempfile.TemporaryDirectory(ignore_cleanup_errors=True) as folder:
        started = subprocess.Popen(
            [
                os.environ["LEGEND_LITE_SERVER"],
                "0",
                "--query-store",
                folder,
                "--duckdb-library",
                os.environ["LEGEND_LITE_SERVER_DUCKDB"],
            ],
            env={**os.environ, "RUNFILES_DIR": runfiles, "JAVA_RUNFILES": runfiles},
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            text=True,
        )
        assert started.stdout is not None
        said = ""
        for line in started.stdout:
            said += line
            if at := re.search(r"Legend HTTP server started on port (\d+)", line):
                break
        else:
            raise RuntimeError(f"lite's server did not start:\n{said}")
        threading.Thread(target=lambda: [None for _ in started.stdout or ()], daemon=True).start()
        try:
            yield ll.LiteServer(f"http://127.0.0.1:{at[1]}")
        finally:
            started.terminate()
            started.wait(timeout=60)


class TheServersValues(TheValues):
    def test_each_value_is_the_one_every_runner_answers(self):
        with lites_server() as lite:
            self.said("type: DuckDB; specification: DuckDB { }; auth: Test;", where="server", server=lite)
            # a pivot whose columns only the data names, which Python refuses by itself
            model = TYPED["model"].replace("{CONNECTION}", "type: DuckDB; specification: DuckDB { }; auth: Test;")
            pivot = "|#TDS\n  day:Integer, side:String, n:Integer\n  1, buy, 2\n  1, sell, 3\n#->pivot(~[side], ~[n: x|$x.n : y|$y->sum()])"
            self.assertEqual(
                ll.run_query(model, pivot, RUNTIME, server=lite), [{"day": 1, "buy__|__n": 2, "sell__|__n": 3}]
            )

    def test_a_year_or_a_month_alone_is_the_text_that_a_run_here_answers(self):
        model = TYPED["model"].replace("{CONNECTION}", "type: DuckDB; specification: DuckDB { }; auth: Test;")
        with lites_server() as lite:
            for query, rows in (
                ("|%2019", [{"value": "2019"}]),
                (
                    "|#TDS\n  a:Integer\n  1\n#->extend(~[m: r|%2019-03, y: r|%2019])",
                    [{"a": 1, "m": "2019-03", "y": "2019"}],
                ),
            ):
                self.assertEqual(ll.run_query(model, query, RUNTIME, server=lite), rows)

    def test_a_file_that_it_refuses_before_it_is_read_is_refused_in_its_words(self):
        with lites_server() as lite, tempfile.TemporaryDirectory() as folder:
            path = Path(folder, "trades.csv")
            # larger than what a connection holds unread; then larger than the server takes
            for size, why in (
                (20, "Authorization: Negotiate"),
                (70, "takes no file as large as this one: its --max-body"),
            ):
                with path.open("wb") as file:
                    file.truncate(size << 20)
                with self.assertRaisesRegex(ll.LegendError, why):
                    ll.load("the model", "t::D", "t::Trades", {"TRADE": path}, server=lite)


class WhatIsAsked(unittest.TestCase):
    """A stand-in for the server: each request it is sent, and the next of ``answers`` for it."""

    def setUp(self):
        self.asked, self.answers, self.tokens = [], [], []
        case = self

        class Handler(http.server.BaseHTTPRequestHandler):
            def answered(self):
                sent = self.rfile.read(int(self.headers["Content-Length"]))
                case.asked.append((self.command, self.path, self.headers["Authorization"], sent))
                case.tokens.append((self.headers["X-Snowflake-Token"], self.headers["X-Snowflake-Token-Type"]))
                status, body, *headers = case.answers.pop(0)
                self.send_response(status)
                for name, value in headers:
                    self.send_header(name, value)
                self.end_headers()
                self.wfile.write(body if isinstance(body, bytes) else json.dumps(body).encode())

            do_POST = do_PUT = answered

            def log_message(self, format, *args):
                pass

        stand_in = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        threading.Thread(target=stand_in.serve_forever, daemon=True).start()
        self.addCleanup(stand_in.server_close)
        self.addCleanup(stand_in.shutdown)
        self.tickets = 0
        self.address = f"http://127.0.0.1:{stand_in.server_port}"
        self.lite = ll.LiteServer(self.address + "/", signs_in=self.ticket)

    def ticket(self):
        self.tickets += 1
        return f"Negotiate ticket-{self.tickets}"

    def load(self, **more):
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder, "trades.csv")
            path.write_text("ID\na\n", encoding="utf-8")
            return ll.load("the model", "t::D", "t::Trades", {"TRADE": path}, server=self.lite, **more)

    def test_a_query_is_read_by_the_server_and_run_as_whoever_asks(self):
        tree = {"_type": "lambda", "body": [{"_type": "decimal", "value": 1.5}], "parameters": []}
        self.answers = [
            (200, {"query": tree}),
            (200, {"shape": "VALUE", "columns": [{"name": "value", "type": "Integer"}], "rows": [[2**63]]}),
        ]
        self.assertEqual(ll.run_query("the model", "|1.5D", "t::RT", server=self.lite), [{"value": 2**63}])
        (_, parse, nobody, text), (_, run, who, request) = self.asked
        self.assertEqual([parse, nobody, json.loads(text)], ["/api/lite/v1/query/parse", None, {"text": "|1.5D"}])
        self.assertEqual([run, who], ["/api/lite/v1/query/run", "Negotiate ticket-1"])
        self.assertEqual(
            json.loads(request), {"model": "the model", "query": tree, "runtime": "t::RT", "format": "json"}
        )

    def test_the_rights_a_deployment_needs_are_asked_with_nobodys_ticket(self):
        listed = {"says": "none", "accounts": []}
        self.answers = [(200, listed)]
        self.assertEqual(ll.rights("the model", "t::D", server=self.lite), listed)
        ((_, path, nobody, request),) = self.asked
        self.assertEqual([path, nobody], ["/api/lite/v1/deployment/rights", None])
        self.assertEqual(json.loads(request), {"model": "the model", "deployment": "t::D"})

    def test_a_load_sends_its_file_then_itself_each_with_a_ticket_of_its_own(self):
        row = {"dataset": "TRADE", "batch": 1}
        self.answers = [
            (200, {}),
            (200, {"rows": [row], "next": [{"name": "t::Views", "rows": [{"dataset": "V", "batch": 1}]}]}),
        ]
        self.assertEqual(self.load(request="eod-1"), [row, {"dataset": "V", "batch": 1}])
        (sent, at, first, file), (_, run, second, request) = self.asked
        asked = json.loads(request)
        self.assertEqual(
            [sent, first, second, file, run],
            ["PUT", "Negotiate ticket-1", "Negotiate ticket-2", b"ID\na\n", "/api/lite/v1/deployment/run"],
        )
        self.assertEqual(at, "/api/lite/v1/deployment/files/" + asked["command"]["load"]["files"][0]["digest"])
        self.assertEqual([asked["deployment"], asked["command"]["load"]["request"]], ["t::D", "eod-1"])

    def test_what_follows_a_load_and_fails_is_said_with_what_landed(self):
        row = {"dataset": "TRADE", "batch": 1}
        self.answers = [
            (200, {}),
            (200, {"rows": [row], "next": [{"name": "t::A", "failed": "why"}, {"name": "t::B", "rows": [row]}]}),
        ]
        with self.assertRaises(ll.NotRefreshed) as raised:
            self.load()
        self.assertEqual([raised.exception.rows, raised.exception.failed], [[row, row], {"t::A": "why"}])
        self.answers = [(200, {}), (200, {"rows": [row], "next": [{"failed": "they read each other"}]})]
        with self.assertRaisesRegex(ll.NotRefreshed, "they read each other"):
            self.load()

    def test_a_refusal_is_the_servers_and_an_answer_that_never_came_is_said(self):
        self.answers = [(401, {"kind": "signIn", "message": "show who you are"})]
        with self.assertRaisesRegex(ll.LegendError, "^show who you are$") as raised:
            self.lite.rows_of("the model", {}, "t::RT")
        self.assertEqual(raised.exception.kind, "signIn")
        failed = b'{"shape":"RELATION","columns":[{"name":"n","type":"Integer"}],"rows":[[1]'
        self.answers = [
            (
                200,
                failed + b'],"status":{"end":"failed","rows":1,"error":{"kind":"data","message":"division by zero"}}',
            ),
            (200, failed),
            (502, b"<html>"),
        ]
        for said in (
            (ll.LegendError, "^division by zero$"),
            (server.NoAnswer, "cut short"),
            (server.NoAnswer, "answered 502"),
        ):
            with self.assertRaisesRegex(*said):
                self.lite.rows_of("the model", {}, "t::RT")
        # an answer cut short, and a server whose database was lost
        for ended in ((200, b'{"rows":'), (500, {"kind": "internal", "message": "the connection was lost"})):
            self.answers = [(200, {}), ended]
            with self.assertRaisesRegex(server.NoAnswer, "how the command ended is not known .*it may have landed"):
                self.load()
        self.answers = [(200, {}), (503, {"kind": "busy", "message": "in use"})]
        with self.assertRaisesRegex(ll.LegendError, "^in use$"):
            self.load()
        self.answers = [(502, b"")]
        with self.assertRaisesRegex(server.NoAnswer, "^trades.csv was not sent, and nothing landed: .*answered 502"):
            self.load()

    def test_a_snowflake_token_goes_with_each_request_that_opens_a_database_and_never_in_the_clear(self):
        # one that is new each time it is asked for, as a company's sign-in service gives it
        given = (("OAUTH", f"the token {n}") for n in itertools.count(1))
        self.lite = ll.LiteServer(self.address, snowflake=lambda: next(given))
        value = {"columns": [{"name": "value", "type": "Integer"}], "rows": [[1]]}
        self.answers = [(200, {"query": {}}), (200, value), (200, {}), (200, {"rows": [], "next": []})]
        ll.run_query("the model", "|1", "t::RT", server=self.lite)
        self.load()
        # a file and the load of it are one person's by one token
        self.assertEqual(self.tokens, [(None, None), ("the token 1", "OAUTH")] + [("the token 2", "OAUTH")] * 2)
        self.assertFalse(any(b"the token" in sent or "token" in path for _, path, _, sent in self.asked))
        with self.assertRaisesRegex(ValueError, "the way is not https"):
            ll.LiteServer("http://lite.example.com", snowflake=lambda: ("OAUTH", "the token"))
        ll.LiteServer("https://lite.example.com", snowflake=lambda: ("OAUTH", "the token"))

    def test_nobodys_ticket_goes_where_the_server_points(self):
        self.answers = [(307, b"", ("Location", self.address + "/elsewhere"))]
        with self.assertRaisesRegex(server.NoAnswer, "answered 307"):
            self.lite.rows_of("the model", {}, "t::RT")
        self.assertEqual(len(self.asked), 1)

    def test_one_road_is_given(self):
        for run in (
            lambda: ll.run_query("m", "|1", "t::RT", server=self.lite, opens=print),
            lambda: ll.deploy("m", "t::D", server=self.lite, opens=print),
        ):
            with self.assertRaisesRegex(ValueError, "give one"):
                run()
        with self.assertRaisesRegex(ValueError, "named by its address"):
            ll.LiteServer("lite.example.com")
        self.assertEqual(self.asked, [])


if __name__ == "__main__":
    unittest.main()
