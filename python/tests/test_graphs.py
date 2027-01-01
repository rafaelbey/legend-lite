"""Made-up graphs of teams (graphs.py) on DuckDB files, which one writes at a time."""

import contextlib

import duckdb
import graphs


class OnFiles(graphs.Graphs):
    writers = 1
    WORLDS = range(60)
    worlds = 0

    def begins(self, world):
        self.worlds += 1

    def file(self):
        return (self.folder / f"shared{self.worlds}.duckdb").as_posix()

    def connection(self):
        return f"type: DuckDB; specification: DuckDB {{ path: '{self.file()}'; }}; auth: Test;"

    def session(self, team):
        return {}

    @contextlib.contextmanager
    def reads(self):
        with duckdb.connect(self.file()) as c:
            yield lambda statement: c.execute(statement).fetchall()

    def give(self, team):
        pass
