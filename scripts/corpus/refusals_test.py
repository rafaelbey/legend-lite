"""Every feature a refusal of lite's may name (com.legend.error.CatalogFeature) is a row of the parity catalog."""
import re
import sys
from pathlib import Path

named = re.findall(r'^    [A-Z0-9_]+\("([^"]+)"\)[,;]$', Path(sys.argv[1]).read_text(encoding="utf-8"), re.M)
catalog = {line.split("\t")[0] for line in Path(sys.argv[2]).read_text(encoding="utf-8").splitlines()[2:]}
assert named, "CatalogFeature.java lists no feature this test reads"
assert len(set(named)) == len(named), f"a feature is listed twice: {sorted(named)}"
assert set(named) <= catalog, f"no feature of parity/features.tsv: {sorted(set(named) - catalog)}"
