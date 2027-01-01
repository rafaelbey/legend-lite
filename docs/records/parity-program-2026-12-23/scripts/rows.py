"""Step 0 (a): lite's stress verdicts as rows, each failure given a verdict and a cause.

  python3 rows.py <ledger dir> <suffix ('' or '-h2')> <database> <out.tsv>

Reads the pass, fail and skipped ledgers //compatibility/test-runner:stress_tool writes. Verdicts: right; wrong (rows
differ from the calculator's, or the database raised); refused (lite says it cannot); not judged and skipped (the test
runner's gaps). The cause is read from lite's own message.
"""
import collections, re, sys
d, suf, db, out = sys.argv[1:5]

def cause(r):
    if r.startswith('matchesOracle'):
        if re.search(r"expected '[^']*\+0000', got '", r): return 'wrong', 'a DateTime in a graph fetch printed without its zone'
        if re.search(r'expected \d+ elements, got \d+', r): return 'wrong', 'a different number of rows'
        m = re.search(r'expected (-?[\d.]+), got (-?[\d.]+)\)', r)
        if m and '.' in m.group(1) + m.group(2) and abs(float(m.group(1)) - float(m.group(2))) < 1e-6: return 'wrong', 'a Float differs in its last digits'
        if re.search(r'expected [^,]+, got null\)', r): return 'wrong', 'a value where lite answers nothing'
        if re.search(r'expected null, got ', r): return 'wrong', 'nothing where lite answers a value'
        if 'defects=' in r: return 'wrong', 'a checked graph fetch: the defects differ'
        return 'wrong', 'a value differs'
    if 'Out of Range Error' in r or 'Numeric value out of range' in r: return 'wrong', 'the database raises (integer overflow or shift)'
    if re.search(r'reached a dialect|reached H2|Function "[A-Z_0-9]+" not found|no spelling yet', r): return 'refused', "a platform function H2's dialect does not write"
    if r.startswith('refused by name'): return 'not judged', 'an assertion kind the runner does not judge (EqualTo)'
    if 'no class admits the body' in r: return 'refused', 'a service whose query takes a parameter'
    if 'class-query dispatch needs exactly one' in r: return 'refused', 'several mappings of the runtime bind the class'
    if 'closing quote and the next comma' in r: return 'refused', 'test data: a quoted CSV cell (semi-structured documents)'
    if 'derived graph leaf' in r: return 'refused', 'a graph fetch leaf that is a derived property over another class'
    if 'multiple set IDs' in r: return 'refused', 'all() over a class mapped by several sets'
    if 'is not mapped in mapping' in r: return 'refused', 'a property the mapping maps another way (not found)'
    if 'expected StrictTime, got String' in r: return 'refused', 'a StrictTime literal'
    if 'does not bind to a connection' in r: return 'refused', 'a query over two stores'
    if 'instance literal has no row scope' in r: return 'refused', 'an instance literal in a query'
    if 'unknown function' in r: return 'refused', 'a function lite does not have'
    if 'Collection element must have a multiplicity' in r: return 'refused', 'a collection of optional values'
    if r.startswith('harness'): return 'refused', "the test runner's own refusal"
    if r.startswith('multi-execution'): return 'skipped', 'a multi-execution service'
    if r.startswith('provisioning spans several stores'): return 'skipped', 'test data for several stores'
    m = re.sub(r"'[^']*'", "'…'", re.sub(r'\d+', 'N', r))
    return 'refused', m[:90]

rows = []
for kind in ('pass', 'fail', 'skipped'):
    for l in open(f'{d}/stress-suites-{kind}{suf}.txt', encoding='utf-8'):
        l = l.rstrip('\n')
        if not l.strip(): continue
        head, reason = l.split(' :: ', 1)
        svc, suite, test = [x.strip() for x in head.split(' / ')]
        v, c = ('right', '') if kind == 'pass' else cause(reason)
        rows.append((svc, suite, test, db, v, c, '' if kind == 'pass' else reason[:300].replace('\t', ' ')))
with open(out, 'w', encoding='utf-8') as f:
    f.write('service\tsuite\ttest\tdatabase\tverdict\tcause\tlite says\n')
    for r in sorted(rows):
        if r[4] != 'right': f.write('\t'.join(r) + '\n')
v = collections.Counter(r[4] for r in rows)
print(db, 'tests', len(rows), dict(v))
c = collections.Counter((r[4], r[5]) for r in rows if r[4] != 'right')
for (vv, cc), n in c.most_common(): print(f'  {n:4d}  {vv:10s}  {cc}')
