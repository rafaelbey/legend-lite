"""
A query that names its own runtime: the services of 99-environment-services.pure
(docs/records/parity-program-2026-12-23/climb/execution-environments.md; ENGINE_SURFACE.tsv SV-32).

Every other service of the corpus names its mapping and runtime beside its query. These leave them to the query, as a
service saved from Studio does. Each re-asks an existing service, so its expected rows are that service's and the oracle
computes nothing new:

  OR_  the query ends in `->from(<mapping>, <runtime>)` and the service names no mapping and no runtime;
  EE_  a Multi whose query ends in `->from(stress::Environments->get($env))`, tested once a key. The keys are the flat
       mapping and stress::DenseMapping, which mean the same (unreached.py's DMF_ and DMD_ pairs), so one query
       answers one set of rows through either.

Not here, since legend-engine (4.145.0) has no answer of its own to compare with: a `get` of a written key or of a
group. Its test runner fails on some, runs others over other data than the test's, and does not compile the rest
(register: service-test-environment-by-written-key, service-test-group-data-by-master-key,
multi-execution-written-environment-key). Lite answers them (ServiceTestOwnRuntimeTest).
"""
from __future__ import annotations

import copy

import emit

ENVIRONMENTS = "stress::Environments"
KEYS = [("FLAT", "stress::AllMapping", "stress::RT"), ("DENSE", "stress::DenseMapping", "stress::DenseRT")]

# The services re-asked: a projection with a filter, a sort and a limit, deep joins, a groupBy, a legacy TDS, a
# relation mapping, and graph fetches.
OWN_RUNTIME = [
    "stress::Q0_TradeInstrSectorCptyTraderBook", "stress::Q10_TradeFilterSortLimit", "stress::DSGroup_SalesCredit",
    "stress::DSDeep_TradeReport", "stress::VT_Extend", "stress::RMR_Deals", "stress::G0_TradeTree", "stress::G1_UnionTree",
]
BY_KEY = ["stress::DMF_AccountingRule", "stress::DMF_JournalEntry", "stress::DMF_ClearedTrade"]


def _renamed(spec, prefix: str, doc: str):
    out = copy.copy(spec)
    out.name = "stress::" + prefix + spec.short
    out.pattern = spec.pattern + "/" + prefix.lower().rstrip("_")
    out.doc = doc
    return out


def own_runtime(spec):
    return _renamed(spec, "OR_", f"{spec.short}'s query, naming its mapping and runtime itself.")


def by_key(spec):
    out = _renamed(spec, "EE_", f"{spec.short}'s query over an execution environment's mapping and runtime, by key.")
    out.params = [("env", "String", "1")]
    out.cases = [(f"expected_rows_{key}", {"env": key}) for key, _m, _r in KEYS]
    return out


def _ending_in(query: str, source: str) -> str:
    """`query`, `    query: ...;`, with `->from(source)` as its last step."""
    end = "};" if query.endswith("};") else ";"
    return f"{query[:-len(end)]}\n        ->from({source}){end}"


def _service(spec, execution: str, expected, note: str) -> str:
    return (f"Service {spec.name}\n{{\n    pattern: '{spec.pattern}';\n    documentation: '{spec.doc}';\n{execution}\n"
            .replace("'s query", "\\'s query").replace("environment's", "environment\\'s")
            + emit.test_suite(spec, expected, note) + "\n}")


def render(emitted: dict) -> str:
    out = []
    for name in OWN_RUNTIME:
        base, expected = emitted[name]
        spec = own_runtime(base)
        query = emit.graph_text(spec) if spec.graph else emit.query_text(spec)
        source = f"{spec.mapping or emit.MAPPING}, {spec.runtime or emit.RUNTIME}"
        out.append(_service(spec, f"    execution: Single\n    {{\n{_ending_in(query, source)}\n    }}", expected,
                            f"{base.short}'s rows."))
    for name in BY_KEY:
        base, expected = emitted[name]
        spec = by_key(base)
        query = _ending_in(emit.query_text(spec), f"{ENVIRONMENTS}->get($env)")
        out.append(_service(spec, f"    execution: Multi\n    {{\n{query}\n    }}",
                            [(test, given, expected) for test, given in spec.cases],
                            f"{base.short}'s rows, through either key."))
    executions = ",\n".join(f"    {key}:\n    {{\n      mapping: {mapping};\n      runtime: {runtime};\n    }}"
                            for key, mapping, runtime in KEYS)
    return (f"ExecutionEnvironment {ENVIRONMENTS}\n{{\n  executions:\n  [\n{executions}\n  ];\n}}\n\n"
            + "\n\n".join(out))


def specs(asked) -> list:
    """The specs written, each a service of `asked` re-asked (executed.all_specs counts them with it)."""
    held = {s.name: s for s in asked}
    return [own_runtime(held[n]) for n in OWN_RUNTIME] + [by_key(held[n]) for n in BY_KEY]
