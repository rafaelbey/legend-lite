"""Which tables' seeded rows differ between two revisions of 93-testdata.pure."""
import re, subprocess, sys
def show(rev):
    return subprocess.run(["git", "show", f"{rev}:core/src/test/resources/stress/93-testdata.pure"], capture_output=True, text=True, check=True).stdout
def tables(text):
    out, name, rows = {}, None, []
    for l in text.splitlines():
        m2 = re.match(r"\s*default\.([A-Z][A-Z_0-9]+):\s*$", l)
        if m2:
            if name: out[name] = rows
            name, rows = m2.group(1), []
        elif name is not None:
            rows.append(l.strip())
    if name: out[name] = rows
    return out
a, b = tables(show(sys.argv[1])), tables(show(sys.argv[2]))
print(len(a), "tables on base;", len(b), "on head")
for n in sorted(set(a) | set(b)):
    if n not in a: print(f"  added    {n}: {len(b[n])} lines")
    elif n not in b: print(f"  removed  {n}")
    elif a[n] != b[n]:
        ha, hb = (a[n][0] if a[n] else ''), (b[n][0] if b[n] else '')
        print(f"  changed  {n}: {len(a[n])} -> {len(b[n])} lines; header {'same' if ha == hb else 'differs'}")
