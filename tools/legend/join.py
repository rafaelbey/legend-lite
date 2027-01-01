"""join.py <out> <file>...: Legend files as one text, in the order given."""
import pathlib
import sys

out, *files = sys.argv[1:]
pathlib.Path(out).write_text("\n".join(pathlib.Path(f).read_text(encoding="utf-8") for f in files), encoding="utf-8", newline="\n")
