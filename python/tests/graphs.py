"""Teams that build on each other's products (docs/designs/2026-12-29-teams-use-each-others-models.md), by graphs and orders
that are made up: what each view must hold, and who is behind, are worked out here from the feeds alone and compared with
the database after every step."""

import contextlib
import dataclasses
import random
import tempfile
import unittest
from collections.abc import Callable
from pathlib import Path
from typing import Any

import legend_lite as ll

IDS = "abcdef"
LETTERS = "ABCDEF"
# the tests they are dealt to, so that a build runs them beside one another
PARTS = 4

Rows = dict[str, int]


@dataclasses.dataclass(frozen=True)
class Says:
    """What a node works out of its sources, as its text says it: ``by`` times the number, those above ``above``. ``wide``: how
    many columns it has beside those that anybody reads."""

    by: int
    above: int
    wide: int = 0

    def worked(self):
        """What a text that reads it says of it: the columns it does not read are not there."""
        return dataclasses.replace(self, wide=0)


@dataclasses.dataclass
class Node:
    """An access point, of rows worked out as it is read or of a materialized view's. ``of``: the nodes it reads, None the
    team's own feed."""

    name: int
    team: int
    kept: bool
    joined: bool
    of: list[int | None]


@dataclasses.dataclass
class Landed:
    """What a view last landed: its rows, how often they have changed, its team's part of what it is worked out from (None where it
    has never landed), and the state of each other team's access point it read."""

    rows: Rows = dataclasses.field(default_factory=dict)
    changes: int = 0
    of: Any = None
    others: dict[int, Any] = dataclasses.field(default_factory=dict)


class World:
    """The teams' feeds, texts and deploys, with no database."""

    def __init__(self, nodes: list[Node], says: dict[int, Says], teams: int, deltas: frozenset[int]):
        self.nodes, self.teams = nodes, teams
        # the teams whose feeds bring what has changed, and not all there is
        self.deltas = deltas
        self.text = dict(says)
        self.deployed: dict[int, Says] = {}
        self.feeds: list[Rows] = [{} for _ in range(teams)]
        # each load, and those of them that changed a row
        self.batches = [0] * teams
        self.changes = [0] * teams
        self.landed = {node.name: Landed() for node in nodes if node.kept}

    def copy(self):
        its = World(self.nodes, self.text, self.teams, self.deltas)
        its.deployed, its.feeds = dict(self.deployed), list(self.feeds)
        its.batches, its.changes = list(self.batches), list(self.changes)
        its.landed = dict(self.landed)
        return its

    def of(self, team):
        return [node for node in self.nodes if node.team == team]

    # ---- rows

    def shown(self, name: int) -> Rows:
        """The rows of an access point, as its team deployed it."""
        node = self.nodes[name]
        return self.landed[name].rows if node.kept else self.worked(node, self.deployed)

    def worked(self, node: Node, by: dict[int, Says]) -> Rows:
        """The rows of ``node`` by the texts ``by`` of its team."""
        read = [self.read(node, source, by) for source in node.of]
        says = by[node.name]
        if node.joined:
            first, second = read
            all_ = {key: first[key] + second[key] for key in first if key in second}
        else:
            all_ = {}
            for rows in read:
                for key, number in rows.items():
                    all_[key] = all_.get(key, 0) + number
        return {key: number * says.by for key, number in all_.items() if number * says.by > says.above}

    def read(self, node: Node, source: int | None, by) -> Rows:
        if source is None:
            return self.feeds[node.team]
        its = self.nodes[source]
        return self.shown(source) if its.kept or its.team != node.team else self.worked(its, by)

    # ---- states: two are equal where nothing that the rows are worked out from has moved

    def state(self, name: int) -> Any:
        node = self.nodes[name]
        if node.kept:
            return ("view", name, self.landed[name].changes)
        return (self.deployed[name], tuple(self.source(node, source) for source in node.of))

    def source(self, node: Node, source: int | None) -> Any:
        if source is None:
            return ("feed", node.team, self.changes[node.team])
        its = self.nodes[source]
        if its.kept or its.team != node.team:
            return self.state(source)
        return (self.deployed[source].worked(), tuple(self.source(its, of) for of in its.of))

    def own(self, node: Node) -> Any:
        """What ``node``'s team says and has loaded of what it is worked out from."""
        its: list[Any] = [self.text[node.name].worked()]
        for source in node.of:
            if source is None:
                its.append(self.batches[node.team])
            elif self.nodes[source].team == node.team and not self.nodes[source].kept:
                its.append(self.own(self.nodes[source]))
        return its

    def current(self, node: Node) -> bool:
        landed = self.landed[node.name]
        return landed.of == self.own(node) and all(state == self.state(other) for other, state in landed.others.items())

    # ---- who reads whom

    def direct(self, node: Node) -> list[int]:
        """The other teams' access points that ``node`` reads by itself or by its team's, but for its team's views."""
        all_: list[int] = []
        for source in node.of:
            if source is not None and self.nodes[source].team != node.team:
                all_.append(source)
            elif source is not None and not self.nodes[source].kept:
                all_ += self.direct(self.nodes[source])
        return sorted(set(all_))

    def views(self, node: Node) -> list[int]:
        """The views of its own team that ``node`` stands on, itself one of them where it is."""
        all_ = [node.name] if node.kept else []
        for source in node.of:
            if source is not None and self.nodes[source].team == node.team:
                all_ += self.views(self.nodes[source])
        return sorted(set(all_))

    def stands_on(self, name: int) -> set[int]:
        """Every access point of another team behind ``name``, through as many teams as there are."""
        node = self.nodes[name]
        near = set() if node.kept else set(self.direct(node))
        for view in self.views(node):
            near |= set(self.direct(self.nodes[view]))
        return near.union(*(self.stands_on(other) for other in near))

    # ---- what the teams do

    def refresh(self, team: int, may_be_empty: bool) -> dict[int, bool] | None:
        """Whether each view of ``team`` had landed already, all of them or none, since they land as one batch; None where the
        refresh is refused, for one has no rows."""
        views = [node for node in self.of(team) if node.kept]
        if all(self.current(node) for node in views):
            return {node.name: True for node in views}
        # each after what it stands on, which has landed by then, whosever product it is read through
        after = self.copy()
        for node in views:
            was, rows = after.landed[node.name], after.worked(node, after.text)
            if not rows and not may_be_empty:
                return None
            others = {other: after.state(other) for other in self.direct(node)}
            after.landed[node.name] = Landed(rows, was.changes + (rows != was.rows), self.own(node), others)
        self.landed = after.landed
        return {node.name: False for node in views}


def made_up(random_: random.Random) -> World:
    """Three to six teams, each with an access point or more; ``back``: one team may read what reads its own."""
    teams = random_.randint(3, 6)
    back = random_.random() < 0.35
    # the rest are of two teams: views that are refreshed together, over points that move together, are where it is hard
    busy = random_.sample(range(teams), 2)
    owners = list(range(teams)) + [random_.choice(busy) for _ in range(random_.randint(2, 5))]
    if back:
        random_.shuffle(owners)
    else:
        owners.sort()
    nodes: list[Node] = []
    says: dict[int, Says] = {}
    for name, team in enumerate(owners):
        earlier: list[int | None] = [None, *range(name)]
        others = [n for n in range(name) if nodes[n].team != team]
        of = [random_.choice(others if others and random_.random() < 0.7 else earlier)]
        while len(of) < 3 and random_.random() < 0.5:
            more = random_.choice(others if others and random_.random() < 0.6 else earlier)
            if more not in of:
                of.append(more)
        nodes.append(
            Node(
                name,
                team,
                random_.random() < 0.2 + 0.7 * name / len(owners),
                len(of) == 2 and random_.random() < 0.4,
                of,
            )
        )
        says[name] = Says(random_.randint(1, 3), random_.choice([-1000, -1000, -1000, 5]))
    return World(nodes, says, teams, frozenset(team for team in range(teams) if random_.random() < 0.5))


class Graphs(unittest.TestCase):
    """A database says how each team signs in (``session``) and how one gives its product to all (``give``)."""

    own = ""
    SEED = 20261230
    # more of them by hand, for a change of what a refresh reads or records
    WORLDS = range(120)
    STEPS = 10
    # whether two may write at once
    writers = 2
    group = "tables_{}"

    def setUp(self):
        folder = tempfile.TemporaryDirectory(ignore_cleanup_errors=True)
        self.addCleanup(folder.cleanup)
        self.folder = Path(folder.name)
        self.files = 0

    def begins(self, world: World):
        """A database with nothing in it."""
        raise NotImplementedError

    def connection(self) -> str:
        raise NotImplementedError

    def session(self, team: int) -> dict[str, Any]:
        raise NotImplementedError

    def reads(self) -> contextlib.AbstractContextManager[Callable[[str], list[tuple]]]:
        """What gives the rows of a statement of whoever may read everything."""
        raise NotImplementedError

    def give(self, team: int):
        """``team`` gives all it has deployed to every other."""
        raise NotImplementedError

    def meanwhile(self, team: int, at: int, what) -> dict[str, Any]:
        """The session of ``team``, in which ``what`` is called once, before the ``at``-th view that reads another
        team's is worked out."""
        raise NotImplementedError

    def hurried(self, team: int) -> dict[str, Any]:
        """The session of ``team`` which does not wait for what another holds, but raises ``self.waited``."""
        raise NotImplementedError

    waited: type[Exception] = Exception

    # ---- the model

    def at(self, team: int) -> str:
        return f"{self.own}team{LETTERS[team].lower()}"

    def text(self, world: World, upto: int | None = None, says: dict[int, Says] | None = None, edges=()) -> str:
        """The one model of all the teams. ``edges``: nodes whose sources are others than theirs."""
        by, instead = says or world.text, dict(edges)
        parts = []
        for team in range(world.teams):
            at, letter = self.at(team), LETTERS[team]
            its = [node for node in world.of(team) if upto is None or node.name <= upto]
            # in another order than each stands on the next, which nobody has to write them in
            views = sorted((node for node in its if node.kept), key=lambda node: node.name * 7 % 5)
            csv = "CSV(parseHeader=true, quoteCharacter='\"')"
            brings, gone = f"Snapshot<{csv}>", ""
            if team in world.deltas:
                brings = f"Delta<{csv}> deleteIndicator=DeleteIndicator(deleteField='GONE', deleteValues=['1'])"
                gone = ", GONE: Varchar(1)[1]"
            parts.append(
                f"###Lakehouse\nIngest {at}::Feed {brings} "
                f"writeMode=BatchMilestoned datasetGroup={self.group.format(letter.lower())}\n"
                f"[ ROWS_{letter}( ID: Varchar(20)[1], N: BigInt[1]{gone} ) pk=[ ID ]; ]\n"
            )
            if views:
                kept = "".join(
                    f"  K{node.name}( |{self.query(world, node, by, instead)} ) pk=[ ID ] writeMode=BatchMilestoned;\n"
                    for node in views
                )
                parts.append(f"Ingest {at}::Views datasetGroup={self.group.format(letter.lower())}\n[\n{kept}]\n")
            deploys = [f"{at}::Feed", *([f"{at}::Views"] if views else []), *([f"{at}::Out"] if its else [])]
            parts.append(f"Deployment {at}::On {{ deploys: [ {', '.join(deploys)} ]; history: {at}::Db; }}\n")
            if its:
                points = ",\n".join(
                    f"  p{node.name}: LH(|"
                    + (
                        f"#I{{{at}::Views.K{node.name}}}#->latest()->select(~[ID, N])"
                        if node.kept
                        else self.query(world, node, by, instead)
                    )
                    + ")"
                    for node in its
                )
                parts.append(
                    f"###DataProduct\nDataProduct {at}::Out\n{{ accessPoints: [ its ('Its') [\n{points} ] ] }}\n"
                )
            parts.append(
                f"###Relational\nDatabase {at}::DB ( )\n###Connection\n"
                f"RelationalDatabaseConnection {at}::Db {{ store: {at}::DB; {self.connection()} }}\n"
            )
        return "".join(parts)

    def query(self, world: World, node: Node, by: dict[int, Says], instead) -> str:
        read = [self.source(world, node, source) for source in instead.get(node.name, node.of)]
        says = by[node.name]
        if node.joined and node.name not in instead:
            rows = (
                f"{read[0]}->join({read[1]}->rename(~ID, ~J)->rename(~N, ~O), JoinKind.INNER, {{a, b|$a.ID == $b.J}})"
            )
            rows += "->extend(~S: r|$r.N + $r.O)"
        else:
            rows = read[0] + "".join(f"->concatenate({more})" for more in read[1:])
            rows += "->groupBy(~[ID], ~[S: r|$r.N : y|$y->sum()])"
        rows += f"->extend(~M: r|$r.S * {says.by})->select(~[ID, M])->rename(~M, ~N)->filter(r|$r.N > {says.above})"
        return rows + "".join(f"->extend(~W{i}: r|{i})" for i in range(says.wide))

    def source(self, world: World, node: Node, source: int | None) -> str:
        if source is None:
            return f"#I{{{self.at(node.team)}::Feed.ROWS_{LETTERS[node.team]}}}#->latest()->select(~[ID, N])"
        its = world.nodes[source]
        if its.kept and its.team == node.team:
            return f"#I{{{self.at(its.team)}::Views.K{source}}}#->latest()->select(~[ID, N])"
        return f"#P{{{self.at(its.team)}::Out.p{source}}}#->select(~[ID, N])"

    # ---- a team's acts, in the database and in the world

    def deploy(self, world: World, team: int, upto: int | None = None, session=None):
        ll.deploy(self.text(world, upto), f"{self.at(team)}::On", **(session or self.session(team)))
        self.give(team)
        world.deployed.update({n.name: world.text[n.name] for n in world.of(team) if upto is None or n.name <= upto})

    def load(self, world: World, team: int, rows: Rows, session=None):
        self.files += 1
        path = self.folder / f"{LETTERS[team]}{self.files}.csv"
        lines = [f"{key},{number}" for key, number in rows.items()]
        if team in world.deltas:
            lines = [f"{line},0" for line in lines] + [f"{key},0,1" for key in world.feeds[team] if key not in rows]
        head = "ID,N,GONE" if team in world.deltas else "ID,N"
        path.write_text("\n".join([head, *lines, ""]), encoding="utf-8")
        given = {f"ROWS_{LETTERS[team]}": path}
        its = session or self.session(team)
        ll.load(self.text(world), f"{self.at(team)}::On", f"{self.at(team)}::Feed", given, **its)
        world.batches[team] += 1
        world.changes[team] += rows != world.feeds[team]
        world.feeds[team] = rows

    def refresh(self, world: World, team: int, may_be_empty: bool, session=None) -> dict[int, bool] | None:
        """Whether each view had landed already, as the database says it; None where it is refused for having no rows."""
        views = [f"K{node.name}" for node in world.of(team) if node.kept]
        try:
            rows = ll.refresh(
                self.text(world),
                f"{self.at(team)}::On",
                f"{self.at(team)}::Views",
                may_be_empty=views if may_be_empty else (),
                **(session or self.session(team)),
            )
        except Exception as refused:
            if "is empty" not in str(refused):
                raise
            return None
        return {int(row["dataset"][1:]): row["already_landed"] for row in rows}

    # ---- what the database says

    def schema(self, team: int) -> str:
        return f"{self.at(team)}::Out".replace("::", "__")

    def compared(self, world: World, said: str):
        with self.reads() as sql:
            self.compared_by(sql, world, said)

    def compared_by(self, sql: Callable[[str], list[tuple]], world: World, said: str):
        states: dict[int, tuple] = {}
        reads: dict[int, list] = {}
        for team in range(world.teams):
            its = [node.name for node in world.of(team) if node.name in world.deployed]
            for name in its:
                rows = sql(f"SELECT ID, N FROM {self.schema(team)}.p{name}")
                self.assertEqual(
                    sorted((key, int(n)) for key, n in rows), sorted(world.shown(name).items()), f"p{name}, {said}"
                )
                reads[name] = []
            for point, number, digest in sql(f"SELECT access_point, number, digest FROM {self.schema(team)}.refreshed"):
                states[int(point.rpartition(".p")[2])] = (int(number), digest)
            columns = "access_point, reads, direct, number, digest, read_at"
            for point, *row in sql(f"SELECT {columns} FROM {self.schema(team)}.refreshed_from"):
                reads[int(point.rpartition(".p")[2])].append(row)
        self.assertEqual(states.keys(), world.deployed.keys(), said)
        for name in world.deployed:
            node = world.nodes[name]
            names = {int(row[0].rpartition(".p")[2]) for row in reads[name]}
            self.assertEqual(names, world.stands_on(name), f"what p{name} stands on, {said}")
            behind, right = [], []
            for other, direct, number, digest, at in reads[name]:
                its = int(other.rpartition(".p")[2])
                if direct and at is not None:
                    behind.append((its, (int(number), digest) != states[its]))
            for view in world.views(node):
                landed = world.landed[view]
                right += [(other, state != world.state(other)) for other, state in landed.others.items()]
            self.assertEqual(sorted(behind), sorted(right), f"whether p{name} is behind, {said}")

    # ---- the orders

    def every_view_holds_what_its_team_read_and_says_whether_it_is_behind(self, part: int):
        for number in self.WORLDS[part::PARTS]:
            with self.subTest(world=number):
                self.played(random.Random(self.SEED + number))

    def test_part_1(self):
        self.every_view_holds_what_its_team_read_and_says_whether_it_is_behind(0)

    def test_part_2(self):
        self.every_view_holds_what_its_team_read_and_says_whether_it_is_behind(1)

    def test_part_3(self):
        self.every_view_holds_what_its_team_read_and_says_whether_it_is_behind(2)

    def test_part_4(self):
        self.every_view_holds_what_its_team_read_and_says_whether_it_is_behind(3)

    def played(self, random_: random.Random):
        world = made_up(random_)
        self.begins(world)
        steps: list[str] = [
            f"{n.name}: team {n.team}, {'a view' if n.kept else 'read'} of {n.of}, {world.text[n.name]}"
            for n in world.nodes
        ]
        # each team deploys as soon as what it reads is there, so one that is read by what it reads deploys again
        for node, after in zip(world.nodes, [*world.nodes[1:], None], strict=True):
            if after is None or after.team != node.team:
                self.deploy(world, node.team, node.name)
        self.compared(world, "\n".join([*steps, "deployed"]))
        for _ in range(self.STEPS):
            steps.append("")
            self.step(world, random_, steps)
            self.compared(world, "\n".join(steps))
        for team in range(world.teams):
            self.deploy(world, team)
        # a view that reads what stands on another of its own refresh takes one more
        for _ in world.nodes:
            landed = [self.refreshes(world, team, True) for team in range(world.teams)]
            if all(done for its in landed for done in (its or {}).values()):
                break
        else:
            self.fail("never all refreshed\n" + "\n".join(steps))
        self.compared(world, "\n".join([*steps, "all refreshed"]))
        for name, view in world.landed.items():
            self.assertEqual(view.rows, world.worked(world.nodes[name], world.text), "\n".join(steps))
            self.assertTrue(all(state == world.state(other) for other, state in view.others.items()), "\n".join(steps))

    def refreshes(self, world: World, team: int, may_be_empty: bool):
        if not any(node.kept for node in world.of(team)):
            return {}
        right = world.refresh(team, may_be_empty)
        self.assertEqual(self.refresh(world, team, may_be_empty), right, f"the refresh of team {team}")
        return right

    def rows(self, random_: random.Random) -> Rows:
        return {key: random_.randint(1, 20) for key in random_.sample(IDS, random_.randint(1, 5))}

    def step(self, world: World, random_: random.Random, steps: list[str]):
        team = random_.randrange(world.teams)
        what = random_.choices(
            ["load", "refresh", "edit", "meanwhile", "circle"], [3, 5, 2, 2 if self.writers > 1 else 0, 1]
        )[0]
        steps[-1] = f"{what} of team {team}"
        if what == "load":
            self.load(world, team, self.rows(random_))
        elif what == "refresh":
            self.refreshes(world, team, random_.random() < 0.7)
        elif what == "edit":
            self.edited(world, team, random_, steps)
        elif what == "circle":
            self.circle(world, random_, steps)
        else:
            self.landed_meanwhile(world, random_, steps)

    def edited(self, world: World, team: int, random_: random.Random, steps: list[str]):
        """Another number in a node's text, or a column more; deployed, or not yet."""
        node = random_.choice(world.of(team))
        was = world.text[node.name]
        wider = not node.kept and random_.random() < 0.5
        world.text[node.name] = (
            dataclasses.replace(was, wide=was.wide + 1) if wider else dataclasses.replace(was, by=was.by % 3 + 1)
        )
        steps[-1] = f"p{node.name} is {world.text[node.name]} now"
        if random_.random() < 0.7:
            self.deploy(world, team)
            steps[-1] += ", deployed"

    def circle(self, world: World, random_: random.Random, steps: list[str]):
        """A team that would read what stands on it, by a model that does not say so: its deploy is refused."""
        closes = [
            (n, m)
            for n in range(len(world.nodes))
            for m in range(len(world.nodes))
            if n in world.stands_on(m) and world.nodes[n].team != world.nodes[m].team
        ]
        if not closes:
            return
        name, last = random_.choice(closes)
        node, other = world.nodes[name], world.nodes[last]
        steps[-1] = f"p{name} would read p{last}, which stands on it"
        # nobody else's text says what it reads
        plain = [(n.name, [None]) for n in world.nodes if n.team != node.team]
        model = self.text(world, edges=[*plain, (name, [None, last])])
        with self.assertRaises(Exception, msg="\n".join(steps)) as said:
            ll.deploy(model, f"{self.at(node.team)}::On", **self.session(node.team))
        self.assertIn(
            f"p{name} reads {self.at(other.team)}::Out.p{last}, which stands on", str(said.exception), "\n".join(steps)
        )

    def landed_meanwhile(self, world: World, random_: random.Random, steps: list[str]):
        """Another team lands or deploys as a refresh runs: the refresh is of the state before that whole, or of the one after."""
        teams = [team for team in range(world.teams) if any(node.kept for node in world.of(team))]
        if not teams:
            return
        # most of them where it matters: two views that read others, and one of those who lands
        several = [t for t in teams if sum(n.kept and bool(world.direct(n)) for n in world.of(t)) > 1]
        team = random_.choice(several if several and random_.random() < 0.8 else teams)
        views = [node for node in world.of(team) if node.kept]
        near = {t for t in range(world.teams) if t != team and self.moves(world, t, views)}
        far = [t for t in range(world.teams) if t != team]
        other = random_.choice(sorted(near) if near and random_.random() < 0.8 else far)
        reads = sum(bool(world.direct(view)) for view in views) or 1
        # its text is another now, so that there is something to land
        says = world.text[views[0].name]
        world.text[views[0].name] = dataclasses.replace(says, by=says.by % 3 + 1)
        moved, may_be_empty, at = world.copy(), random_.random() < 0.8, random_.randint(1, reads)
        rows, edits, wanted = self.rows(random_), random_.random() < 0.25, random_.random() < 0.5
        steps[-1] = (
            f"refresh of team {team}, p{views[0].name} {world.text[views[0].name]}, and before it works out view {at} of those that read others "
        )
        done = []

        def lands():
            session = self.hurried(other)
            try:
                if edits:
                    node = world.of(other)[0]
                    says = moved.text[node.name]
                    moved.text[node.name] = dataclasses.replace(says, by=says.by % 3 + 1)
                    done.append(f"p{node.name} of team {other} is {moved.text[node.name]}, deployed")
                    self.deploy(moved, other, session=session)
                elif wanted and any(node.kept for node in world.of(other)):
                    done.append(f"a refresh of team {other}")
                    self.assertEqual(self.refresh(moved, other, True, session), moved.refresh(other, True))
                else:
                    done.append(f"a load of team {other}")
                    self.load(moved, other, rows, session)
            except self.waited:
                done[-1] += ", which would have waited"
                self.taken_back(moved, world)

        said = self.refresh(world, team, may_be_empty, self.meanwhile(team, at, lands))
        steps[-1] += done[0] if done else "nothing"
        before, after = world.copy(), moved.copy()
        # what the other did was before this refresh was committed
        orders = [(before.refresh(team, may_be_empty), before), (after.refresh(team, may_be_empty), after)]
        before.text = dict(moved.text)
        for node in world.of(other):
            if node.name in moved.deployed:
                before.deployed[node.name] = moved.deployed[node.name]
            if node.kept:
                before.landed[node.name] = moved.landed[node.name]
        for each in ("feeds", "batches", "changes"):
            getattr(before, each)[other] = getattr(moved, each)[other]
        wrong = []
        for right, its in orders:
            try:
                self.assertEqual(said, right, "\n".join(steps))
                self.compared(its, "\n".join(steps))
            except AssertionError as e:
                wrong.append(str(e))
                continue
            self.become(world, its)
            return
        self.fail("neither before nor after\n" + "\n---\n".join(wrong))

    def moves(self, world: World, team: int, views: list[Node]) -> bool:
        """Whether a load of ``team`` moves what ``views`` read, with no refresh between."""
        after = world.copy()
        after.changes[team] += 1
        return any(after.state(other) != world.state(other) for view in views for other in world.direct(view))

    def taken_back(self, moved: World, world: World):
        self.become(moved, world.copy())

    def become(self, world: World, its: World):
        world.text, world.deployed, world.feeds = its.text, its.deployed, its.feeds
        world.batches, world.changes, world.landed = its.batches, its.changes, its.landed
