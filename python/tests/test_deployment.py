"""A load, a refresh and a deploy from Python (legend_lite/deployment.py), held to the runners' shared cases
(engine-client/test/fixtures/deployment-cases.json, docs/designs/2026-12-25-load-and-refresh-from-anywhere.md): what
Java's runner and the page's answer for the same commands (//core:deployment_cases_test,
//engine-client:deployment_cases_test), each case on a DuckDB file of its own."""

import base64
import contextlib
import json
import os
import re
import tempfile
import threading
import unittest
from pathlib import Path

import duckdb

import legend_lite as ll
from legend_lite import _planned, _runs, compiler

FIXTURE = json.loads(Path(os.environ["LEGEND_LITE_DEPLOYMENT_CASES"]).read_text(encoding="utf-8"))
DEPLOYMENT = FIXTURE["deployment"]
TWO = "ID,SYMBOL,QTY,PX,AT\na,AAPL,10,190.25,\nb,MSFT,5,,\n"
# what every database lite opens is opened with
SETTINGS: dict[str, str | bool | int | float | list[str]] = {**_planned.FIXED_SETTINGS}


class Watched:
    """A connection of the caller's that tells ``sent`` of each statement as it is about to run."""

    def __init__(self, connection, sent):
        self._connection, self._sent = connection, sent

    def execute(self, statement, *values):
        self._sent(statement)
        return self._connection.execute(statement, *values)

    def __getattr__(self, name):
        return getattr(self._connection, name)


class OnAFile(unittest.TestCase):
    """A case with a folder of its own: its database, and the files delivered to it."""

    def setUp(self):
        folder = tempfile.TemporaryDirectory(ignore_cleanup_errors=True)
        self.addCleanup(folder.cleanup)
        self.folder = Path(folder.name)
        self.deliveries = 0

    def model(self):
        return FIXTURE["model"].replace("{CONNECTION}", self.connection())

    def connection(self):
        """The database, as a model's connection says one."""
        return f"type: DuckDB; specification: DuckDB {{ path: '{(self.folder / 'history.duckdb').as_posix()}'; }}; auth: Test;"

    def held(self, sql):
        """What the database holds, asked on a connection of the test's own."""
        with contextlib.closing(duckdb.connect(self.folder / "history.duckdb", config=SETTINGS)) as c:
            return [list(row) for row in c.execute(sql).fetchall()]

    def delivered(self, name, content):
        self.deliveries += 1
        folder = self.folder / f"delivery{self.deliveries}"
        folder.mkdir()
        path = folder / name
        path.write_bytes(content if isinstance(content, bytes) else content.encode())
        return path

    def all_land_at_once(self, opens):
        """Four loads of one ingest at the same time after another, each on a connection of its own: a batch each."""
        files = [self.delivered(f"more{n}.csv", f"ID,SYMBOL,QTY,PX,AT\nn{n},AAPL,1,,\n") for n in range(4)]
        start, landed, failed = threading.Barrier(4), [], []

        def one(file):
            start.wait()
            try:
                landed.extend(ll.load(self.model(), DEPLOYMENT, "feed::Trades", {"TRADE": file}, opens=opens))
            except Exception as e:  # noqa: BLE001 -- shown below
                failed.append(e)

        threads = [threading.Thread(target=one, args=(file,)) for file in files]
        for t in threads:
            t.start()
        for t in threads:
            t.join()
        self.assertEqual(failed, [])
        self.assertEqual(sorted(row["batch"] for row in landed), [2, 3, 4, 5])


class TheSharedCases(OnAFile):
    """On a DuckDB file; test_deployment_postgres.py has them on a Postgres server, test_deployment_iceberg.py in a catalog."""

    database_type = "DuckDB"
    # how a command is told to open its session: the file its model names, unless said
    opens = None

    def road(self):
        """Where a command is run: on a session of its own here."""
        return {"opens": self.opens}

    def fresh(self):
        """The database emptied for a case of its own."""
        (self.folder / "history.duckdb").unlink(missing_ok=True)

    def session(self):
        """A command's own session, for a run apart from its door."""
        return _planned.connect(str(self.folder / "history.duckdb"))

    def answer(self, deployment, command):
        """The command given to Python as a program gives it: its rows, each its cells in order."""
        model = self.model()
        kind, asked = next(iter(command.items()))
        if kind == "deploy":
            rows = ll.deploy(model, deployment, **self.road())
        elif kind == "refresh":
            rows = ll.refresh(
                model,
                deployment,
                asked["ingest"],
                **self.road(),
                may_be_empty=asked.get("mayBeEmpty", []),
                attributes=asked.get("attributes"),
                ignore_barrier=asked.get("barrier") == "ignore",
            )
        else:
            files = {}
            for f in asked["files"]:
                path = self.delivered(f["name"], f["text"] if "text" in f else base64.b64decode(f["base64"]))
                files.setdefault(f["dataset"], []).append(path)
            handed = {f["dataset"]: f["handed"] for f in asked["files"] if "handed" in f}
            more = {"request": asked.get("request"), "may_be_empty": asked.get("mayBeEmpty", [])}
            more |= {"attributes": asked.get("attributes"), "rows": asked.get("rows")}
            more |= {"may_be_missing": asked.get("mayBeMissing", [])}
            # a dataset's one file is given as itself
            files = {dataset: its if len(its) > 1 else its[0] for dataset, its in files.items()}
            rows = (
                self.handed(model, deployment, asked, files, handed)
                if handed
                else ll.load(model, deployment, asked["ingest"], files, **self.road(), **more)
            )
        return [list(row.values()) for row in rows]

    def breaks(self, deployment, check):
        """What breaks the rule a step asks for, each row by its ID, a comparison's by its source's, beside the id it has
        everywhere."""
        found = ll.check_rule(self.model(), check["rule"], deployment, rows=check.get("rows", 0), **self.road())
        shown = [
            [[row["ID" if "ID" in row else "ID_SOURCE"], row["DQ_LOGICAL_DEFECT_ID"]] for row in each["rows"]]
            for each in found
        ]
        return [
            [each["rule"], each["breaks"], sorted(rows, key=lambda row: row[0] or 0)]
            for each, rows in zip(found, shown, strict=True)
        ]

    def broken(self, check):
        """And of a rule on a class, which names its own place to run: each object by its id, beside every constraint it
        breaks."""
        return [
            [
                each["rule"],
                each["breaks"],
                sorted([one["value"]["id"], [defect["id"] for defect in one["defects"]]] for one in each["rows"]),
            ]
            for each in ll.check_rule(self.model(), check["rule"], rows=check.get("rows", 0), **self.road())
        ]

    def handed(self, model, deployment, asked, files, handed):
        """A run handed another file than its plan names: the door plans what it hands, so its two halves are apart."""
        from legend_lite.deployment import _measured

        said = [{"dataset": d, "name": p.name, **_measured(p)} for d, p in files.items()]
        plan, _ = compiler.command_plan(
            model, deployment, {"load": {"ingest": asked["ingest"], "files": said, "request": asked["request"]}}
        )
        others = {f["digest"]: self.delivered(f["name"], handed[f["dataset"]]) for f in said}
        with contextlib.closing(self.session()) as database:
            return _runs.run_command(plan, database, others, compiler.file_lines(self.database_type))[0]

    def landed(self, deployment, step, says):
        """What the step's run has landed, its own rows and then each refresh's; one that ends as failed says so, and why
        each that is not refreshed is not."""
        refused = {each.get("name"): each["refused"] for each in step.get("next", []) if "refused" in each}
        self.assertEqual(step.get("failed", False), bool(refused), says)
        if not refused:
            return self.answer(deployment, step["command"])
        with self.assertRaises(ll.NotRefreshed) as raised:
            self.answer(deployment, step["command"])
        ended = raised.exception
        self.assertEqual(list(ended.failed), [name for name in refused if name is not None], says)
        for name, words in refused.items():
            self.assertIn(words, str(ended) if name is None else ended.failed[name], says)
        return [list(row.values()) for row in ended.rows]

    def test_python_answers_each_case_as_javas_runner_does(self):
        cases = [case for case in FIXTURE["cases"] if self.database_type not in case.get("notOn", [])]
        self.assertGreater(len(cases), 0)
        for case in cases:
            with self.subTest(case["name"]):
                self.fresh()
                deployment = case.get("deployment", DEPLOYMENT)
                deployed = case.get("deployed", deployment)
                if deployed is not None:
                    self.answer(deployed, {"deploy": {}})
                for step in case["steps"]:
                    says = f"{case['name']} -- {step['says']}"
                    if "broken" in step:
                        self.assertEqual(self.broken(step["check"]), step["broken"], says)
                    elif "check" in step:
                        self.assertEqual(self.breaks(deployment, step["check"]), step["breaks"], says)
                    elif "refused" in step:
                        with self.assertRaises(Exception) as refused:
                            self.answer(deployment, step["command"])
                        words = step.get("refusedOn", {}).get(self.database_type, step["refused"])
                        self.assertIn(words, str(refused.exception), says)
                    else:
                        followed = [row for each in step.get("next", []) for row in each.get("answer", [])]
                        self.assertEqual(self.landed(deployment, step, says), step["answer"] + followed, says)
                    for table in step["tables"]:
                        self.assertEqual(self.held(table["sql"]), table["rows"], says)


class ALoad(OnAFile):
    def setUp(self):
        super().setUp()
        self.deploy()

    def deploy(self, **more):
        ll.deploy(self.model(), DEPLOYMENT, **more)

    def load(self, model=None, **more):
        files = {"TRADE": self.delivered("trades[2026].csv", TWO)}
        return ll.load(model or self.model(), DEPLOYMENT, "feed::Trades", files, **more)

    def test_each_row_is_by_its_columns_names_and_an_id_is_made_where_none_is_said(self):
        landed = {"dataset": "TRADE", "batch": 1, "already_landed": False, "incoming": 2, "inserted": 2}
        self.assertEqual(self.load(), [{**landed, "updated": 0, "terminated": 0}])
        self.assertEqual(self.load(), [{**landed, "already_landed": True, "updated": 0, "terminated": 0}])

    def test_the_session_a_program_opens_is_its_loads_alone_and_closed(self):
        (self.folder / "history.duckdb").unlink()
        opened = []

        def opens():
            opened.append(duckdb.connect(self.folder / "own.duckdb", config=SETTINGS))
            return opened[-1]

        self.deploy(opens=opens)
        opened.clear()
        self.assertEqual(self.load(opens=opens)[0]["inserted"], 2)
        with self.assertRaisesRegex(duckdb.ConnectionException, "closed"):
            opened[0].execute("SELECT 1")
        self.assertFalse((self.folder / "history.duckdb").exists(), "the file the model names is not opened")

    def test_a_session_whose_database_would_lose_rows_is_refused(self):
        with self.assertRaisesRegex(ValueError, "SET disabled_optimizers = 'projection_pullup'"):
            self.load(opens=duckdb.connect)

    def test_what_python_does_not_run_is_refused_by_name_and_nothing_is_written(self):
        (self.folder / "history.duckdb").unlink()
        cloud = "type: BigQuery; specification: BigQuery { projectId: 'p'; defaultDataset: 'd'; };"
        model = FIXTURE["model"].replace("{CONNECTION}", cloud + " auth: GCPApplicationDefaultCredentials;")
        model = re.sub(r"deploys: \[ feed::Trades,[^\]]*\]", "deploys: [ feed::Trades ]", model)
        with self.assertRaisesRegex(
            _runs.LoadRefused, "a deployment on a BigQuery database is not run from Python yet"
        ):
            self.load(model)
        self.assertEqual(self.held("SELECT table_name FROM information_schema.tables"), [])

    def test_loads_at_once_all_land(self):
        # DuckDB refuses the later of two that add a batch to one ingest, and Python runs it again
        self.load()
        shared = duckdb.connect(self.folder / "history.duckdb", config=SETTINGS)
        self.addCleanup(shared.close)
        self.all_land_at_once(shared.cursor)


class TheRights(OnAFile):
    def test_they_are_listed_before_a_deploy_and_no_database_is_asked(self):
        on_a_file = ll.rights(self.model(), DEPLOYMENT)
        self.assertRegex(on_a_file["says"], "^DuckDB has no accounts")
        self.assertEqual(on_a_file["accounts"], [])
        self.assertFalse((self.folder / "history.duckdb").exists())
        server = (
            "type: Postgres; specification: Static { name: 'lake'; host: 'nowhere.invalid'; port: 5432; }; auth: Test;"
        )
        # Postgres reads no Parquet file, which one of the shared cases' ingests has
        model = FIXTURE["model"].replace("{CONNECTION}", server).replace("Delta<Parquet>", "Delta<CSV>")
        listed = {each["account"]: each for each in ll.rights(model, DEPLOYMENT)["accounts"]}
        self.assertEqual(
            list(listed)[:3], [f"gives rights on {DEPLOYMENT}", f"deploys {DEPLOYMENT}", "loads feed::Trades"]
        )
        loads = listed["loads feed::Trades"]
        self.assertEqual(loads["by"], f"gives rights on {DEPLOYMENT}")
        self.assertIn(
            {
                "object": "table public.trade",
                "right": "SELECT, INSERT",
                "why": "what it lands",
                "statement": "GRANT SELECT, INSERT ON public.trade TO <loads feed::Trades>",
            },
            loads["rights"],
        )
        with self.assertRaisesRegex(ll.LegendError, "the model declares no Deployment feed::Off"):
            ll.rights(model, "feed::Off")


class AClash(OnAFile):
    """A change that DuckDB refuses only because another came first: the cases that every runner is held to
    (engine-client/test/fixtures/clashes.json)."""

    def setUp(self):
        super().setUp()
        self.shared = json.loads(Path(os.environ["LEGEND_LITE_CLASHES"]).read_text(encoding="utf-8"))

    def raised(self, words):
        """The failure DuckDB raises in ``words``, by the kind that leads them."""
        kinds = {
            "TransactionContext Error": duckdb.TransactionException,
            "Constraint Error": duckdb.ConstraintException,
            "HTTP Error": duckdb.HTTPException,
        }
        return kinds[words.partition(": ")[0]](words)

    def test_a_clash_is_told_from_another_failure(self):
        for failure in self.shared["failures"]:
            words, clash = failure["words"], failure["clash"]
            self.assertEqual(_runs._clashed(self.raised(words)), clash, failure["says"])
            if words.startswith("TransactionContext Error: "):
                self.assertFalse(_runs._clashed(ValueError(words)), words)

    def test_every_clash_that_duckdb_has_is_known_for_one(self):
        for n, meeting in enumerate(self.shared["meetings"]["each"]):
            with contextlib.closing(duckdb.connect(self.folder / f"meeting{n}.duckdb", config=SETTINGS)) as mine:
                for statement in self.shared["meetings"]["tables"]:
                    mine.execute(statement)
                others = mine.cursor()
                others.begin()
                others.execute(meeting["others"])
                mine.begin()
                with self.assertRaises(duckdb.Error, msg=meeting) as refused:
                    mine.execute(meeting["mine"])
                    others.commit()
                    mine.commit()
                self.assertEqual(_runs._clashed(refused.exception), meeting["clash"], (meeting, refused.exception))

    def test_a_plan_is_sent_again_as_often_as_by_every_runner(self):
        def load(row, opens=None):
            file = self.delivered("trades.csv", f"ID,SYMBOL,QTY,PX,AT\n{row},AAPL,1,,\n")
            return ll.load(self.model(), DEPLOYMENT, "feed::Trades", {"TRADE": file}, opens=opens)

        def ask(opens):
            return ll.run_query(self.model(), "|#I{feed::Trades.TRADE}#->select(~[ID])", DEPLOYMENT, opens=opens)

        ll.deploy(self.model(), DEPLOYMENT)
        load("first")
        for n, run in enumerate(self.shared["runs"]):
            words, tries = self.shared["refusals"][run["refused"]], []
            reads, joins = run["kind"] == "read", run["kind"] == "in the caller's transaction"

            def refuses(
                statement, run=run, words=words, tries=tries, its="FROM TRADE" if reads else "INSERT INTO TRADE"
            ):
                if its in statement:
                    tries.append(statement)
                    if len(tries) <= run["times"]:
                        raise self.raised(words)

            def opens(refuses=refuses, joins=joins):
                connection = duckdb.connect(self.folder / "history.duckdb", config=SETTINGS)
                if joins:
                    connection.begin()
                return Watched(connection, refuses)

            before = self.held("SELECT id FROM trade ORDER BY id")
            with self.subTest(run["says"]):
                try:
                    ask(opens) if reads else load(f"n{n}", opens)
                    landed = True
                except duckdb.TransactionException as refused:
                    landed = False
                    # a load is a transaction of its own, and refused in another before any of it is sent
                    self.assertIn("within a transaction" if joins else words, str(refused))
                self.assertEqual(landed, run["lands"])
                self.assertEqual(len(tries), 0 if joins else run["tries"])
                after = self.held("SELECT id FROM trade ORDER BY id")
                self.assertEqual(after, sorted([*before, *([[f"n{n}"]] if run["lands"] else [])]))

    def test_files_of_one_name_are_told_by_as_much_of_their_paths_as_it_takes(self):
        from legend_lite.deployment import _names

        for paths, names in (
            (
                ["/home/me/emea/trades.csv", "/home/me/amer/trades.csv", "/home/me/prices.csv"],
                ["emea/trades.csv", "amer/trades.csv", "prices.csv"],
            ),
            (["1/emea/t.csv", "2/emea/t.csv", "t.csv"], ["1/emea/t.csv", "2/emea/t.csv", "t.csv"]),
            (["../t.csv", "t.csv"], ["t.csv", "t.csv"]),
            (["t.csv", "t.csv"], ["t.csv", "t.csv"]),
        ):
            told = _names([Path(p) for p in paths])
            self.assertEqual([told[Path(p)] for p in paths], names)


if __name__ == "__main__":
    unittest.main()
