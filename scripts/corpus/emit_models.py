"""
legend-engine's engine model integration tests (EMIT, docs/emit/emit.md in its sources), listed for lite's run of them
(//compatibility/test-runner:emit_verdicts).

  python3 emit_models.py <out.tsv> <a file that lists every file of the models, one a line>

One line a model (`*.emit.yaml`): its name, its own Pure files, its dependencies' files, the features its authors tag
it with. The files are resolved as EMITModelLoader does. A model's tests are its own files' alone: a dependency's are
run by the model that owns them (emit.md section 4.6).
"""
from __future__ import annotations

import posixpath
import re
import sys
from pathlib import Path

# what tells no feature apart: every model has them (emit.md section 6.2)
SCAFFOLDING = "scaffolding:"


def model_name(path: str) -> str:
    """`legend-engine-xt-relationalStore-emit/relational-union`: the module, for two modules hold a model of one name."""
    module = path.split("/src/test/resources/")[0].rsplit("/", 1)[-1]
    return module + "/" + path.rsplit("/", 1)[-1].removesuffix(".emit.yaml")


def glob_regex(glob: str) -> re.Pattern[str]:
    """A Java `glob:` pattern: `*` stays in one folder, `**` does not."""
    out = []
    for part in re.split(r"(\*\*|\*|\?)", glob):
        out.append({"**": ".*", "*": "[^/]*", "?": "[^/]"}.get(part, re.escape(part)))
    return re.compile("".join(out) + r"\Z")


class Models:
    def __init__(self, files: list[str], load) -> None:
        self.files = set(files)
        self.load = load

    def source(self, base: str, src: dict) -> list[tuple[str, str]]:
        """(the path under the source's root, the file) of each file a source names."""
        out = []
        for f in src.get("files") or []:
            path = posixpath.normpath(posixpath.join(base, src["root"], f))
            if path not in self.files:
                raise SystemExit(f"emit_models.py: {base} names {path}, which is not among the models' files")
            out.append((f, path))
        return out

    def sources(self, yaml_path: str) -> tuple[list[tuple[str, str]], list[tuple[str, str]]]:
        """A model's own files and its dependencies', each once."""
        base = posixpath.dirname(yaml_path)
        declared = self.load(yaml_path)["modelSources"]
        own = self.source(base, declared["model"])
        seen = {path for _f, path in own}
        deps = []
        for dep in declared.get("dependencies") or []:
            if "source" in dep:
                inner, below = self.sources(posixpath.normpath(posixpath.join(base, dep["source"])))
                excluded = [glob_regex(g) for g in dep.get("excludes") or []]
                found = [(f, p) for f, p in inner + below
                         if not any(rx.match(posixpath.relpath(p, base)) for rx in excluded)]
            else:
                found = self.source(base, dep)
            for f, path in found:
                if path not in seen:
                    seen.add(path)
                    deps.append((f, path))
        return own, deps


def lines(files: list[str], load) -> list[str]:
    models = Models([posixpath.normpath(f) for f in files], load)
    out = []
    for path in sorted(models.files):
        if not path.endswith(".emit.yaml"):
            continue
        own, deps = models.sources(path)
        features = sorted(f for f in load(path).get("features") or [] if not f.startswith(SCAFFOLDING))
        out.append("\t".join([model_name(path), ",".join(p for _f, p in own), ",".join(p for _f, p in deps),
                              " ".join(features)]))
    names = [line.split("\t")[0] for line in out]
    if len(set(names)) != len(names) or not names:
        raise SystemExit("emit_models.py: no models, or two of one name")
    return sorted(out)


def main() -> None:
    import yaml
    out, files = Path(sys.argv[1]), Path(sys.argv[2]).read_text(encoding="utf-8").splitlines()
    text = "\n".join(lines(files, lambda p: yaml.safe_load(Path(p).read_text(encoding="utf-8"))))
    out.write_text(text + "\n", encoding="utf-8", newline="\n")


if __name__ == "__main__":
    main()
