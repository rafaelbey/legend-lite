"""THE PR SHARD MAP (the CI clean sheet, 2026-12-07, phase 1; docs/records/ci-clean-sheet-2026-12-07/PLAN.md section 14).

Packs every test target of the PR lanes into N shards by MEASURED time, and writes tools/ci/shards.json, which
gate.yml's plan job reads. Generated, never edited by hand; //tools/ci:shards_test holds the committed map against the
lanes' tests (every one in exactly one job).

    python3 tools/ci/shards.py --lanes lanes.tsv --times times.tsv --count 12 > tools/ci/shards.json

--lanes  `lane<TAB>target` for every lane of //gates:lanes (tools/ci/lanes_tsv.sh writes it from `bazel query`).
--times  `target<TAB>seconds`, or the evidence TSV (columns target and best_estimate_s): a run's per-target test time,
         by wall time (tools/ci/run_times.py <run id>).
--count  the number of test shards (the one setting that follows the organization's concurrency).
--cpus   optional `target<TAB>N` for the tests tagged `cpu:N` (repack.sh writes it from `bazel query`): such a test
         holds N of the runner's cores while it runs, so its time counts N times toward its shard's load.
--shards optional `target<TAB>N` for the tests with a shard_count (repack.sh writes it): a target's time is its
         slowest shard's (Bazel's summary gives that), and its N shards all run in its job.
--alone  optional: the tests tagged `exclusive`, one a line (repack.sh writes it). Bazel runs them one after another once
         the job's other tests have ended.

What it decides:
- A platform's map holds the lanes of its platform's suite (tools/ci/platform_suites.bzl; CI where Bazel judges, PR 5,
  2026-12-11): Linux x86-64's every lane (//gates:lanes), the other platforms' //gates:lanes_every_platform's. Within
  them, a test incompatible with the map's platform (its target_compatible_with: it cannot run there) is skipped there
  by Bazel, which exits 0 even when it skips every test of a job (probed with Bazel 9.3.3, 2026-12-10, by the audit of
  CI where Bazel judges' PR 3).
- Lanes whose job does more than `bazel test` are kept out of the shards, in jobs of their own (WHOLE_LANES: the
  warehouse builds its native images first where no build stage built them, checks `bazel run` and keeps its wheel);
  the product build is the workflow's own job. A lane with no part (WHOLE_LANE_PARTS) is one job, which runs its suite
  (`//gates:<lane>`), so a new test of the lane runs there with no repack. A lane in parts, as the warehouse's is in
  Linux x86-64's PR map since 2026-12-11 (CI where Bazel judges, PR 6; the other platforms' maps run it whole), is
  split: each part a job of its own beside the lane's, holding the tests it names, the lane's own job the rest, each by
  its list of tests, so a new test of the lane is in no job, and //tools/ci:shards_test fails, until the map is
  repacked, as for a shard's lane.
- A target in a lane that reaches a native image (C_LANES) needs the C toolchain at analysis; such targets are packed
  into their own shards, which run without --config=no-c. Every other shard runs with it (217 s -> 13 s of analysis).
- The shard count is split between the two pools by their time, at least one shard each, unless --count-c names the
  early C pool's share; inside a pool, longest first onto the shard whose estimated wall is least, a shard's wall being
  max(its longest target, its sum / PARALLEL), and then its `exclusive` tests' times.
- A target with no measured time is given UNMEASURED_S, and listed in the map's "unmeasured" so the next repack has it.
"""

import argparse
import ast
import csv
import json
import os
import sys

# tests a 4-vCPU runner runs at once, measured by wall time (run 47978610275, 2026-12-08: the JVM shards ran their
# tests' wall time 3.3-3.9 times over, the browser shards' 1.8-3.3; tools/ci/run_times.py gives the wall times)
PARALLEL = 3.5
# the C pool's (checks, datacube, ui): their browser and JS tests run fewer at once (2.5; it was 1.5 on in-JVM times,
# 2026-12-07, which read a browser test as 0 s)
PARALLEL_C = 2.5
UNMEASURED_S = 30.0
# the least a test costs a job (2026-12-08): by wall time the 247 tests whose test.xml carries no time took 0.7 s each
# (run 47978610275; 5 s until their wall times were measured)
FLOOR_S = 1.0
# the lanes that reach a native image, whose rule asks for the C toolchain at analysis: their tests go to the C pool. The
# corpora since 2026-12-10 (CI where Bazel judges, PR 5: //spec:corpus_warehouse_verdict reads the GraalVM server; the
# night's map packed them so, as nightly_corpora); the browser harnesses since 2026-12-11 (their lane, out of datacube,
# ui and checks: //query:verify_test reads the warehouse's native image)
C_LANES = {"browser", "checks", "corpora", "datacube", "ui"}
# lane -> noc: a lane kept out of the shards (the warehouse: its native images built first, its wheel kept beside its
# tests; its launch check is //warehouse:launch_test and the job's own `bazel run` step), one job but for its parts.
# Its tests packed into the late shards
# instead measured 9.5 min against 9.7, within a run's noise, for two more jobs at the peak: the user, 2026-12-08,
# "revert the warehouse split"
WHOLE_LANES = {"warehouse": False, "deephaven": False}
# (deephaven, 2026-12-18, phase 2's unit 5 of docs/designs/2026-12-18-deephaven-landing-phase-2.md: the real-server
# tests in a job of their own, so the pinned server, a 270 MB download, is started by one job -- two since phase 4's
# fourth unit, the desk a part of the lane (WHOLE_LANE_PARTS), not every shard; with the C toolchain, as the product
# job builds core, which the job's tests read, and the WebAssembly planner, which its browser test reads since phase
# 3's unit 1: WHOLE_LANE_WAITS)
# A WHOLE LANE'S CHOSEN WAIT: a whole lane's job -> the build stage's jobs it waits for though its tests read none of
# their pieces. A whole lane's job is late, and a late job that names no job waits for every job of the stage
# (stage_wait.py), the last of which ends about 84 s after the product job (tools/ci/builds.json: 356 s against 272).
# The Deephaven lane's corpus test reads no piece of the stage (its first audit, 2026-12-19, took out of its data the
# planner its page never loads): its job waits for the product job, which builds core as the test reads it, with the C
# toolchain and for the machine that runs the test (Bazel's target configuration). The test makes its cases itself: a
# build step's tool is built for the machine that runs the build (the exec configuration), a second build of core the
# product job does not make, which the job would compile itself on every change to core (phase 2's follow-up,
# 2026-12-19, by `bazel cquery`). The test's own code (that tool, the test libraries under it) the job builds where the
# cache has none, as every lane builds its tests' code. Its browser test (phase 3's unit 1, 2026-12-18) reads a piece,
# the WebAssembly planner the product job builds (builds.json's product_heavy), so the job waits for that job by need as
# well; the entry keeps the corpus test's wait its own. The desk's part (WHOLE_LANE_PARTS, phase 4's fourth unit) waits
# for the product job by need alone: its test reads the planner. So placed, the lane's job ended 62 s before the run's
# last job (the PR's run of f710e70397, 2026-12-19): the user, 2026-12-18, "17 we need to get it in to PR CI without
# increasing wall time"
WHOLE_LANE_WAITS = {"deephaven": ("product",)}
# A WHOLE LANE'S PARTS (CI where Bazel judges, PR 6, 2026-12-11; the user, 2026-12-11: "Let's do the PR to bring PR
# under 10 min"): lane -> {a job's key: the packages whose tests it runs}, each a job of its own beside the lane's,
# which keeps the rest and its extra steps (gates-run.yml: its images where no build stage built them, its launch check,
# its wheel). The warehouse lane's DataCube tests: on a change to core the lane's one job ended last (10.3 to 10.5
# minutes, runs 48734590961 and 48737832037), its 19 tests run after the build stage for 218 to 238 s, about 560 s of
# test time on a four-test runner, 214 of them DataCube's eight. Not the tests packed into the late shards, which the
# user reverted on 2026-12-08 (above): the lane's own two jobs, one more at the peak
# The Deephaven lane's longest test, the trading desk, a job of its own (2026-12-18, phase 4's fourth unit of
# docs/designs/2026-12-18-deephaven-landing-phase-4.md; the user, 2026-12-18: "17 we need to get it in to PR CI without
# increasing wall time"): on the Deephaven branch's first CI run the lane's seven tests in one job, four at a time on one
# runner, took 857 s -- the desk 541 s of them -- and ended six minutes after every other job; a part is named by its
# test's label, a prefix as a package's is.
# The cube's and the board's tests, a third job (2026-12-19, phase 5 of docs/DEEPHAVEN_LANDING_PLAN_2026_12_17.md, its
# third unit: they joined the lane once their base checks passed and the user ruled their ticks' budgets, "in a job of
# their own if they would make the run longer", docs/designs/2026-12-18-deephaven-landing-phase-5.md): each judges
# budgets of time on screen, so each runs alone (Bazel's "exclusive", datacube/BUILD.bazel), and an exclusive test in
# the lane's job runs after every other, so after its corpus test (448 s of the 857) rather than beside it; a job of
# their own, two tests one after the other of about 35 and 55 s alone on a quiet four-core machine, ends long before the
# desk's 541 s (the same user's word)
WHOLE_LANE_PARTS = {
    "deephaven": {
        "deephaven_desk": ("//datacube:deephaven_desk_test",),
        # and the browser's own test, whose gestures have budgets too: run beside the lane's others it read up to 253 ms
        # against 150, and 281 against 250
        "deephaven_grids": ("//datacube:deephaven_board_test", "//datacube:deephaven_cube_test",
                            "//datacube:deephaven_test"),
    },
    "warehouse": {"warehouse_datacube": ("//datacube:",)},
}


HERE = os.path.dirname(os.path.abspath(__file__))


def platform_suites(path=os.path.join(HERE, "platform_suites.bzl")):
    """tools/ci/platform_suites.bzl's PLATFORM_SUITES, read as Bazel reads it: one dict literal of strings."""
    with open(path, encoding="utf-8") as f:
        tree = ast.parse(f.read(), path)
    for node in tree.body:
        if isinstance(node, ast.Assign) and [getattr(t, "id", None) for t in node.targets] == ["PLATFORM_SUITES"]:
            return ast.literal_eval(node.value)
    raise ValueError(path + " assigns no PLATFORM_SUITES")


def map_of(platform, here=HERE):
    """The map a platform's CI reads (gates-run.yml's rule): its own, shards-<platform>.json, or the PR map."""
    own = "shards-%s.json" % platform
    return own if os.path.exists(os.path.join(here, own)) else "shards.json"


def suite_of_map(name, suites, here=HERE):
    """The suite the map `name` holds: its platforms' (one suite), or None for a map no platform's CI reads as its own
    (the night's extra map, which names its lanes' root itself)."""
    held = {suites[p] for p in suites if map_of(p, here) == name}
    if len(held) > 1:
        raise ValueError("%s is the map of platforms with different suites: %s" % (name, sorted(held)))
    return held.pop() if held else None


def read_lanes(path):
    lanes = {}
    with open(path, encoding="utf-8") as f:
        for line in f:
            line = line.strip()
            if not line or line.startswith("#"):
                continue
            lane, target = line.split("\t")
            lanes.setdefault(lane, []).append(target)
    return lanes


def read_times(path):
    times = {}
    with open(path, encoding="utf-8") as f:
        rows = list(csv.reader(f, delimiter="\t"))
    header = rows[0]
    if "target" in header:
        ti, si = header.index("target"), header.index("best_estimate_s" if "best_estimate_s" in header else "seconds")
        body = rows[1:]
    else:
        ti, si, body = 0, 1, rows
    for r in body:
        if len(r) > max(ti, si) and r[si]:
            times[r[ti]] = max(times.get(r[ti], FLOOR_S), float(r[si]))
    return times


def read_cpus(path):
    cpus = {}
    if path:
        with open(path, encoding="utf-8") as f:
            for line in f:
                if line.strip():
                    target, n = line.split("\t")
                    cpus[target] = int(n)
    return cpus


def pack(targets, times, n, parallel=PARALLEL, cpus=None, shards=None, needs=None, ready=None, alone=()):
    """Longest first, each target onto the shard where it ends soonest. A late shard starts when the slowest build job
    its tests read is ready (`needs`, `ready`: knob 1, 2026-12-08), so a test that reads a slow job goes where that job
    is waited for already, rather than holding a fast shard back."""
    cpus = cpus or {}
    shards = shards or {}
    needs = needs or {}
    ready = ready or {}
    bins = [{"targets": [], "sum": 0.0, "max": 0.0, "alone": 0.0, "start": 0.0} for _ in range(n)]

    def wall(b):
        return b["start"] + max(b["max"], b["sum"] / parallel) + b["alone"]

    for t in sorted(targets, key=lambda t: (-times.get(t, UNMEASURED_S), t)):
        s = times.get(t, UNMEASURED_S)
        w = s * cpus.get(t, 1) * shards.get(t, 1)
        s, w, by_itself = (0.0, 0.0, w) if t in alone else (s, w, 0.0)
        start = max([ready.get(k, 0.0) for k in needs.get(t, ())] + [0.0])

        def after(b):
            return max(b["start"], start) + max(b["max"], s, (b["sum"] + w) / parallel) + b["alone"] + by_itself

        # on a tie, the shard whose tests a later start would delay least (an empty shard delays none)
        b = min(bins, key=lambda b: (after(b), (max(b["start"], start) - b["start"]) * len(b["targets"])))
        b["targets"].append(t)
        b["start"] = max(b["start"], start)
        b["sum"] += w
        b["max"] = max(b["max"], s)
        b["alone"] += by_itself
    return [(sorted(b["targets"]), wall(b)) for b in bins if b["targets"]]


def build(lanes, times, count, cpus=None, split=None, late=None, count_late=0, needs=None, ready=None,
          parallel=PARALLEL, parallel_c=PARALLEL_C, c_lanes=None, key_prefix="shard", count_c=None, alone=()):
    """`count` early shards and `count_late` late ones: a LATE test reads a piece of the build stage (`late`, from
    tools/ci/builds.json by repack.sh) and its shard starts after the stage; every other test's shard starts with it.
    `count_c`, when given, is the early C pool's share of `count` (else split by load, as the late stage always is)."""
    late = late or set()
    needs = needs or {}
    c_lanes = C_LANES if c_lanes is None else set(c_lanes)
    jobs, pools = [], {(stage, noc): [] for stage in ("early", "late") for noc in (True, False)}
    member = {}
    for lane, targets in lanes.items():
        for t in targets:
            member.setdefault(t, set()).add(lane)
    for t in sorted(member):
        if member[t] & set(WHOLE_LANES):
            continue  # a whole lane's job runs it
        # in any lane that reaches a native image: the C pool
        pools[("late" if t in late else "early", not (member[t] & c_lanes))].append(t)
    for lane, noc in sorted(WHOLE_LANES.items()):
        if lane in lanes:
            # its parts first (WHOLE_LANE_PARTS), each the lane's tests in the packages it names; the lane's job the
            # rest, or its suite where it has no part
            rest, parts = sorted(lanes[lane]), []
            for key, packages in sorted(WHOLE_LANE_PARTS.get(lane, {}).items()):
                part = [t for t in rest if t.startswith(tuple(packages))]
                rest = [t for t in rest if t not in part]
                if part:
                    parts.append((key, part))
            for key, targets in [(lane, rest)] + parts:
                # a whole lane waits for the build jobs its tests read (knob 1, 2026-12-08), and for those named for it
                waits = sorted({k for t in targets for k in needs.get(t, ())} | set(WHOLE_LANE_WAITS.get(key, ())))
                jobs.append({"key": key, "lane": lane, "noc": noc, "targets": targets if parts else ["//gates:" + lane],
                             "est_s": None, "waits_for": waits})
    # a pool's load is its measured time over its parallelism: the C pool's shards run fewer tests at once
    weight = lambda t: times.get(t, UNMEASURED_S) * (cpus or {}).get(t, 1) * (split or {}).get(t, 1)
    shards = []
    for stage, n_stage in (("early", count), ("late", count_late)):
        p = {noc: pools[(stage, noc)] for noc in (True, False)}
        if not any(p.values()):
            continue
        if n_stage < 1:
            raise ValueError("%s tests and no %s shard (--count%s)" % (stage, stage, "-late" if stage == "late" else ""))
        load = {k: sum(weight(t) / (1 if t in alone else parallel if k else parallel_c) for t in v) for k, v in p.items()}
        total = sum(load.values()) or 1.0
        n_c = max(1, round(n_stage * load[False] / total)) if p[False] else 0
        # THE EARLY C POOL'S SHARE, WHEN NAMED (CI where Bazel judges, PR 6, 2026-12-11): split by load, 22 early shards
        # gave it 5, whose level reached the corpora's second door-parity test (//spec:door_parity_corpus_duckdb, 293 s
        # on a change to core): its shard then took 239 targets, the pool's short tests, which a change to core leaves
        # cached but whose analysis comes first -- shard-02's 233 targets analysed for 122 to 126 s before its
        # door-parity test began (runs 48734590961, 48737832037), which ended the shard last of the early ones, at 9.9
        # to 10.2 min
        if stage == "early" and count_c is not None and p[False]:
            n_c = max(1, min(count_c, n_stage - (1 if p[True] else 0)))
        n_noc = max(1, n_stage - n_c) if p[True] else 0
        for noc, n in ((True, n_noc), (False, n_c)):
            for targets, est in pack(p[noc], times, n, parallel if noc else parallel_c, cpus, split,
                                     needs if stage == "late" else None, ready if stage == "late" else None, alone):
                shards.append({"stage": stage, "noc": noc, "targets": targets, "est_s": round(est)})
    shards.sort(key=lambda s: (s["stage"] != "early", -s["est_s"]))
    for i, s in enumerate(shards, 1):
        s["key"] = "%s-%02d" % (key_prefix, i)
        # THE LANES IT HOLDS, for its job's name (the user, 2026-12-07: sane names for developers): each lane and how
        # many of its tests, most first
        held = {}
        for t in s["targets"]:
            for lane in sorted(member[t]):
                held[lane] = held.get(lane, 0) + 1
        s["lanes"] = dict(sorted(held.items(), key=lambda kv: (-kv[1], kv[0])))
        s["title"] = "%s: %s" % (s["key"], ", ".join("%s %d" % kv for kv in s["lanes"].items()))
        # WHAT A LATE SHARD WAITS FOR (knob 1, 2026-12-08): the build stage's jobs its tests read, not the whole stage --
        # the stage's last job (PCT's edge contracts) is read by one shard, and every late shard waited on it
        s["waits_for"] = sorted({k for t in s["targets"] for k in needs.get(t, ())}) if s["stage"] == "late" else []
    unmeasured = sorted(t for v in pools.values() for t in v if t not in times)
    return {
        "generated_by": "tools/ci/shards.py",
        "count": count,
        "count_late": count_late,
        # the early C pool's share, when --count-c named it (repack.sh reads it back as the counts are)
        "count_c": count_c,
        "parallel": parallel,
        "parallel_c": parallel_c,
        # the lanes whose shards keep the C toolchain (the PR map's checks, datacube, ui; the night's extra map its own)
        "c_lanes": sorted(c_lanes),
        "shards": [{k: s[k] for k in ("key", "title", "stage", "noc", "est_s", "waits_for", "lanes", "targets")} for s in shards],
        "whole_lanes": jobs,
        # every lane's tests, for a failure's lane in the job summary (tools/ci/failures-by-lane.py)
        "lanes": {lane: sorted(targets) for lane, targets in sorted(lanes.items())},
        "unmeasured": unmeasured,
    }


def main(argv):
    # repack.sh's question (CI where Bazel judges, PR 5, 2026-12-11): which suite a map holds; nothing for the night's
    # extra map
    if argv[:1] == ["--suite-of-map"]:
        print(suite_of_map(os.path.basename(argv[1]), platform_suites()) or "")
        return
    ap = argparse.ArgumentParser()
    ap.add_argument("--lanes", required=True)
    ap.add_argument("--times", required=True)
    ap.add_argument("--count", type=int, required=True)
    ap.add_argument("--cpus", default="")
    ap.add_argument("--shards", default="")
    ap.add_argument("--alone", default="")
    ap.add_argument("--late", default="", help="the late tests, one a line (repack.sh: rdeps of tools/ci/builds.json)")
    ap.add_argument("--count-late", type=int, default=0)
    ap.add_argument("--count-c", type=int, default=None, help="the early C pool's share of --count (default: by load)")
    ap.add_argument("--needs", default="", help="`test<TAB>job,job`: the build stage's jobs a test reads (repack.sh)")
    ap.add_argument("--builds", default="", help="tools/ci/builds.json: each build job's ready_s")
    # A PLATFORM'S OWN MAP (the nightly redesign, 2026-12-08): the tests its runner runs at once (macOS's 7 GB: one)
    ap.add_argument("--parallel", type=float, default=PARALLEL)
    ap.add_argument("--parallel-c", type=float, default=PARALLEL_C)
    # THE NIGHT'S EXTRA MAP (the nightly redesign, 2026-12-08, §9.5): its lanes that need the C toolchain (comma-separated;
    # the default is the PR lanes' checks, datacube, ui), and its keys' prefix (`extra`: a key unique in the night)
    ap.add_argument("--c-lanes", default=None)
    ap.add_argument("--key-prefix", default="shard")
    a = ap.parse_args(argv)
    late = set(open(a.late, encoding="utf-8").read().split()) if a.late else set()
    alone = set(open(a.alone, encoding="utf-8").read().split()) if a.alone else set()
    needs = {}
    if a.needs:
        for line in open(a.needs, encoding="utf-8"):
            if line.strip():
                t, ks = line.rstrip("\n").split("\t")
                needs[t] = [k for k in ks.split(",") if k]
    ready = {}
    if a.builds:
        b = json.load(open(a.builds, encoding="utf-8"))
        ready = {g["key"]: float(g.get("ready_s", 0)) for g in b["builds"]}
        ready["product"] = float(b.get("product_ready_s", 0))
    json.dump(build(read_lanes(a.lanes), read_times(a.times), a.count, read_cpus(a.cpus), read_cpus(a.shards), late,
                    a.count_late, needs, ready, a.parallel, a.parallel_c,
                    None if a.c_lanes is None else [l for l in a.c_lanes.split(",") if l], a.key_prefix, a.count_c,
                    alone),
              sys.stdout, indent=1, sort_keys=False)
    sys.stdout.write("\n")


if __name__ == "__main__":
    main(sys.argv[1:])
