"""Each EMIT model's Pure files with its dependencies' (transitively): name \t file,file,...
   python3 -I manifest.py <legend-engine root> <out.tsv>"""
import fnmatch, glob, os, sys, yaml
E = os.path.abspath(sys.argv[1]); out = sys.argv[2]
yamls = sorted(p for p in glob.glob(E + '/**/*.emit.yaml', recursive=True) if '/target/' not in p)

def resroot(y):
    d = os.path.dirname(y)
    while d and not d.endswith('/resources'):
        d = os.path.dirname(d)
    return d

def find(base_dirs, rel):
    for b in base_dirs:
        p = os.path.normpath(os.path.join(b, rel))
        if os.path.exists(p):
            return p
    return None

missing = []
def files_of(y, seen):
    if y in seen:
        return []
    seen.add(y)
    doc = yaml.safe_load(open(y, encoding='utf-8'))
    bases = [os.path.dirname(y), resroot(y)]
    out = []
    ms = (doc or {}).get('modelSources') or {}
    for dep in ms.get('dependencies') or []:
        if 'source' in dep:
            p = find(bases, dep['source'])
            if p is None:
                missing.append((y, dep['source'])); continue
            fs = files_of(p, seen)
            ex = dep.get('excludes') or []
            out += [f for f in fs if not any(fnmatch.fnmatch(f, '*' + e) for e in ex)]
        elif 'root' in dep:
            r = find(bases, dep['root'])
            for f in dep.get('files') or []:
                p = os.path.join(r, f) if r else None
                if p and os.path.exists(p): out.append(p)
                else: missing.append((y, f))
    for key, src in ms.items():
        if key == 'dependencies' or not isinstance(src, dict):
            continue
        r = find(bases, src.get('root', '.'))
        for f in src.get('files') or []:
            p = os.path.join(r, f) if r else None
            if p and os.path.exists(p): out.append(p)
            else: missing.append((y, f))
    return out

rows = []
names = set()
for y in yamls:
    fs = []
    for f in files_of(y, set()):
        if f not in fs: fs.append(f)
    name = os.path.relpath(y, E).split('/src/')[0].split('/')[-1] + '__' + os.path.basename(y)[:-len('.emit.yaml')]
    assert name not in names, name
    names.add(name)
    doc = yaml.safe_load(open(y, encoding='utf-8'))
    rows.append((name, fs, doc))
open(out, 'w').write(''.join(f"{n}\t{','.join(fs)}\n" for n, fs, _ in rows if fs))
import json
json.dump([{'name': n, 'files': fs, 'features': d.get('features') or [], 'complexity': d.get('complexity'), 'expect': {k: d[k] for k in d if k not in ('description', 'modelSources', 'features', 'tags', 'title')}} for n, fs, d in rows], open(out + '.json', 'w'), indent=0, default=str)
print(len(rows), 'descriptors;', sum(1 for _, fs, _ in rows if fs), 'with Pure files;', len(missing), 'unresolved references')
for m in missing[:10]: print('  unresolved', os.path.basename(m[0]), m[1])
