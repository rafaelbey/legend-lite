# suite.py: the use-case suite that CI runs (core's UseCasesTest and UseCasesOnEveryDatabaseTest; the files of
# core/src/test/resources/use-cases). It needs the ask tool (../ask/ask.sh: a build of this checkout's core).
#
#   suite.py file <name> <note> <questions.q>...   a file of the suite from question files, each model and question
#                                                  once, with no answers yet; its name goes last in FILES.txt
#   suite.py sheets                                the five sheets' files, from what grid.py and lists.py wrote
#   suite.py ask <build> <folder>                  every file asked of <build> on DuckDB, H2 and SQLite, twice, and each
#                                                  judged sheet once more with its rows unsorted: the raw answers, kept
#   suite.py record <build> <folder>               from those raw answers: each file's answers, a lane's own where its
#                                                  database answers otherwise, each judged where an oracle is, KNOWN.txt
#   suite.py plans <build>                         use-cases/plans: what each other database refuses to plan
#   suite.py changes [<git ref>]                   what this checkout's recorded answers change of <git ref>'s (main's):
#                                                  by file and kind, and each answer of <git ref>'s that moved
#
# A question whose answer changes from one run to the next, on any database, and one whose rows a database cannot
# load, is taken out of its file and written into use-cases/LEFT-OUT.txt: a test cannot hold it, and it stays out.
import collections, io, json, os, re, subprocess, sys
HERE = os.path.dirname(os.path.abspath(__file__)) + '/'
REPO = subprocess.check_output(['git', '-C', HERE, 'rev-parse', '--show-toplevel'], text=True).strip() + '/'
T = REPO + 'core/src/test/'
U = T + 'resources/use-cases/'
ASK = os.environ.get('ASK_SH', HERE + '../ask/ask.sh')
SHEETS = [('sheet-model-to-model', 'grid.q', 'The model-to-model sheet: the ways a mapping fills a property, read every usual way.'),
          ('sheet-lists', 'lists.q', 'The lists sheet: the ways to write a list of an object, read every usual way.'),
          ('sheet-model-to-model-dirty', 'grid.dirty.q', 'The model-to-model sheet over rows a careless source holds: a value '
           'that must be there missing, an object named that is not there, a row twice. No oracle: what lite answers.'),
          ('sheet-lists-dirty', 'lists.dirty.q', 'The lists sheet over rows a careless source holds. No oracle: what lite answers.'),
          ('sheet-model-to-model-mixed', 'grid.mixed.q', 'The model-to-model sheet, the people from records and their orders '
           'from tables through an association.')]


def files():
    return io.open(U + 'FILES.txt', encoding='utf-8').read().split()


def listed(name):
    """<name> is in FILES.txt, last if it was not there."""
    if name not in files():
        io.open(U + 'FILES.txt', 'a', encoding='utf-8').write(name + '\n')


def parse(path):
    """[(kind, head words, body lines)] of a question file; its first line is free text."""
    out = []
    for l in io.open(path, encoding='utf-8', errors='replace').read().split('\n')[1:]:
        if l.startswith('@@'):
            w = l[2:].split()
            out.append((w[0], w[1:], []))
        elif out and l.strip():
            out[-1][2].append(l.rstrip())
    return out


def write(name, note, sources):
    models = {}; used = set(); order = []; byname = {}; left = []
    for path in sources:
        seeds = {}; local = {}
        for kind, head, body in parse(path):
            if kind == 'seed':
                seeds[head[0]] = body
            elif kind == 'model':
                text = '\n'.join(body)
                if re.search(r'type:\s*(?!DuckDB)[A-Za-z]+;\s*specification', text):
                    left.append((path, head[0], 'another database')); continue
                key = ('\n'.join(seeds.get(head[0], [])), text)
                if key not in models:
                    n = head[0]; i = 1
                    while n in used:
                        i += 1; n = '%s_%d' % (head[0], i)
                    used.add(n); models[key] = n
                    order.append([n, seeds.get(head[0]), body, []]); byname[n] = order[-1]
                local[head[0]] = models[key]
            elif kind == 'q' and head[0] in local:
                assert len(body) == 1, (path, head, body)
                qs = byname[local[head[0]]][3]; text = body[0].strip()
                if head[1].endswith('SQL') or head[1].endswith('TRACE'):
                    continue
                if re.search(r'\b(now|today)\(\)', text):
                    left.append((path, head[0] + '/' + head[1], 'reads the clock')); continue
                if any(t == text and r == head[2] for _, r, t in qs):
                    continue
                n = head[1]; i = 1
                while any(q == n for q, _, _ in qs):
                    i += 1; n = '%s_%d' % (head[1], i)
                qs.append((n, head[2], text))
    out = [note]; nq = 0
    for n, seed, model, qs in order:
        if not qs:
            continue
        if seed is not None:
            out += ['@@seed ' + n] + seed
        out += ['@@model ' + n] + model
        for q, r, t in qs:
            out += ['@@q %s %s %s' % (n, q, r), t, '@@a']; nq += 1
    os.makedirs(U, exist_ok=True)
    io.open(U + name + '.txt', 'w', encoding='utf-8').write('\n'.join(out) + '\n')
    listed(name)
    print('%-28s %4d models %5d questions' % (name, sum(1 for o in order if o[3]), nq))
    for x in left:
        print('     left out:', os.path.basename(x[0]), x[1], x[2])


def questions(name):
    """The file without its answers, for the ask tool."""
    ls = io.open(U + name + '.txt', encoding='utf-8').read().rstrip('\n').split('\n'); out = []; i = 0
    while i < len(ls):
        if ls[i].startswith(('@@a', '@@wrong', '@@on')):
            i += 1
            while i < len(ls) and not ls[i].startswith('@@'): i += 1
            continue
        out.append(ls[i]); i += 1
    return '\n'.join(out) + '\n'


def answers(text):
    """question -> the answer as the test says it; None where it is more than one line."""
    out = {}; last = None
    for l in text.split('\n'):
        m = re.match(r'([A-Za-z0-9_]+/\S+) = (.*)$', l)
        if m:
            v = m.group(2)
            if v.startswith('!!'):
                v = re.sub(r'\s+', ' ', v)
                if v.startswith('!! DataError: '):
                    v = re.sub(r'payload [0-9a-f]+ \(\d+ characters\)', 'payload', v)
                    v = re.sub(r'( LINE \d+:|; SQL statement:).*$', '', v).strip()
            else:
                v = '\n'.join(v.split('<<ROW>>')) if v else ''
            out[m.group(1)] = v; last = m.group(1)
        elif l.strip() and last is not None and not l.startswith('Picked up'):
            out[last] = None
    return out


DBS = ('duck', 'h2', 'sqlite')
# the sheets an oracle judges, each with the script that judges it and the file names the script reads and writes
JUDGED = collections.OrderedDict([
    ('sheet-model-to-model', ('compare.py', [], 'lite.%s.%s.x', 'verdict.%s.%s.json')),
    ('sheet-lists', ('compare_lists.py', [], 'lite.lists.%s.%s.x', 'verdict.lists.%s.%s.json')),
    ('sheet-model-to-model-mixed', ('compare.py', ['mixed'], 'lite.mixed.%s.%s.x', 'verdict.mixed.%s.%s.json'))])


def ask(build, raw):
    """Every file asked of <build> on each database, twice with its rows sorted, and each judged sheet once more with
    its rows as the database gives them: <raw>/<file>.<database>.<1|2|list>.out."""
    os.makedirs(raw, exist_ok=True)
    for f in files():
        q = raw + f + '.q'
        io.open(q, 'w', encoding='utf-8').write(questions(f))
        for run in ['1', '2'] + (['list'] if f in JUDGED else []):
            env = dict(os.environ, T='3000', ROWS='<<ROW>>')
            if run == 'list':
                del env['ROWS']
            ps = [subprocess.Popen(['bash', ASK, build, q] + ([] if db == 'duck' else [db]), env=env,
                                   stdout=open('%s%s.%s.%s.out' % (raw, f, db, run), 'wb'), stderr=subprocess.DEVNULL)
                  for db in DBS]
            [p.wait() for p in ps]
            for db in DBS:
                if not os.path.getsize('%s%s.%s.%s.out' % (raw, f, db, run)):
                    sys.exit('the ask tool said nothing for %s on %s: run it by hand to see why' % (f, db))
        print('asked', f); sys.stdout.flush()


def said(raw, f, db, run):
    return answers(io.open('%s%s.%s.%s.out' % (raw, f, db, run), encoding='utf-8', errors='replace').read().replace('\0', ''))


def verdicts(build, raw):
    """{(file, database): {question: verdict}} of the judged sheets (compare.py, compare_lists.py), each database's rows
    as it gives them: a wrong one may be of the order alone, which the test does not hold."""
    out = {}
    for f, (script, more, x, v) in JUDGED.items():
        if f not in files():
            continue
        for db in DBS:
            rows = io.open('%s%s.%s.list.out' % (raw, f, db), 'rb').read().replace(b'\0', b'')
            io.open(HERE + x % (build, db), 'wb').write(rows)
            subprocess.check_output([sys.executable, HERE + script, build, db] + more)
            out[(f, db)] = json.load(open(HERE + v % (build, db)))
    return out


def recorded(text):
    """question -> its query, its answer and why that is wrong (or None), and each lane's own [answer, why wrong]."""
    ls = text.rstrip('\n').split('\n'); out = collections.OrderedDict(); i = 0; q = None; lane = None
    while i < len(ls):
        if not ls[i].startswith('@@'):
            i += 1; continue
        w = ls[i][2:].split(); j = i + 1
        while j < len(ls) and not ls[j].startswith('@@'): j += 1
        body = '\n'.join(ls[i + 1:j]).strip()
        if w[0] == 'q':
            q = out[w[1] + '/' + w[2]] = dict(query=body, answer=None, wrong=None, lanes=collections.OrderedDict()); lane = None
        elif w[0] == 'a':
            q['answer'] = body; lane = None
        elif w[0] == 'on':
            lane = w[1]; q['lanes'][lane] = [body, None]
        elif w[0] == 'wrong' and lane:
            q['lanes'][lane][1] = ls[i][8:]
        elif w[0] == 'wrong':
            q['wrong'] = ls[i][8:]
        i = j
    return out


def on(q, db):
    """(answer, why wrong) of a recorded question on a database."""
    return tuple(q['lanes'][db]) if db in q['lanes'] else (q['answer'], q['wrong'])


def kind(answer):
    return 'fails inside' if answer.startswith('!! DataError: ') else 'breaks' if answer.startswith('!!! ') \
        else 'refused' if answer.startswith('!! ') else 'answer'


def record(build, raw):
    names = files()
    judged = verdicts(build, raw)
    known = []; n = 0
    out_of = collections.OrderedDict()
    if os.path.exists(U + 'LEFT-OUT.txt'):
        for x in io.open(U + 'LEFT-OUT.txt', encoding='utf-8').read().rstrip('\n').split('\n'):
            out_of[x.split('\t')[0]] = x
    for f in names:
        got = {db: [said(raw, f, db, run) for run in ('1', '2')] for db in DBS}
        text = io.open(U + f + '.txt', encoding='utf-8').read()
        ls = text.rstrip('\n').split('\n')
        before = recorded(text)
        out = []; i = 0; here = collections.Counter()
        while i < len(ls):
            l = ls[i]
            if not l.startswith('@@q '):
                if l.startswith(('@@a', '@@wrong', '@@on')):
                    i += 1
                    while i < len(ls) and not ls[i].startswith('@@'): i += 1
                    continue
                out.append(l); i += 1; continue
            _, model, name = l.split()[:3]; k = model + '/' + name; query = ls[i + 1]; i += 2
            told = {db: [r.get(k) for r in got[db]] for db in DBS}
            every = [x for db in DBS for x in told[db]]
            key = '%s: %s' % (f, k)
            if key not in out_of and (any(x is None for x in every) or any(told[db][0] != told[db][1] for db in DBS)):
                out_of[key] = '%s\tnot the same from one run to the next\t%s' % (key, query[:150])
            if key not in out_of and any(x.startswith('!! SEED ') for x in every):
                out_of[key] = '%s\tits rows cannot be loaded\t%s' % (key, next(x for x in every if x.startswith('!! SEED '))[8:158])
            if key in out_of:
                here['left out'] += 1
                continue
            n += 1
            out += [l, query]
            platform = told[DBS[0]][0]
            for db in DBS:
                s = told[db][0]
                assert not any(x.startswith('@@') for x in s.split('\n')) and s == s.strip(), (f, k, db)
                verdict = judged.get((f, db), {}).get(k)
                if db != DBS[0] and s == platform:
                    if verdict == 'WRONG' and judged[(f, DBS[0])].get(k) != 'WRONG':
                        print('    %s on %s: the rows of %s in another order, and wrong: judge it by hand' % (key, db, DBS[0]))
                    continue
                wrong = 'not what legend-pure answers' if verdict == 'WRONG' else None
                # the same rows are right on another database: the fault is their order here, which the test does not hold
                right = [x for x in DBS[1:] if wrong and told[x][0] == s and judged[(f, x)].get(k) == 'ok']
                if right:
                    wrong += ': the order of its rows alone, which %s gets right' % ' and '.join(right)
                if f not in JUDGED and k in before:
                    # a mark put by hand, where no oracle judges, stays while the answer does
                    was, why = on(before[k], db) if db == DBS[0] or db in before[k]['lanes'] else (None, None)
                    if why and was == s:
                        wrong = why
                    elif why:
                        print('    %s on %s was marked wrong and its answer moved: judge it again' % (key, db))
                out += ['@@a' if db == DBS[0] else '@@on ' + db] + ([s] if s else [])
                if wrong:
                    out.append('@@wrong ' + wrong)
                what = 'wrong' if wrong else kind(s)
                why = wrong if wrong else re.sub(r'^!+ ', '', s)
                if what == 'answer' and db != DBS[0] and not platform.startswith('!!'):
                    # an answer no one judged wrong, where the platform's database answers otherwise
                    what, why = 'differs', s.replace('\n', ' ')
                here[(what + 's' if what == 'answer' else what) + ('' if db == DBS[0] else ' on ' + db)] += 1
                if what != 'answer':
                    known.append('%s%s\t%s\t%s' % (key, '' if db == DBS[0] else ' on ' + db, what, why[:110]))
        print('%-28s %s' % (f, ', '.join('%s %d' % x for x in here.items())))
        io.open(U + f + '.txt', 'w', encoding='utf-8').write('\n'.join(out) + '\n')
    io.open(U + 'KNOWN.txt', 'w', encoding='utf-8').write('\n'.join(known) + '\n')
    io.open(U + 'LEFT-OUT.txt', 'w', encoding='utf-8').write(''.join(x + '\n' for x in out_of.values()))
    print('recorded', n, 'questions; left out', len(out_of))


def plans(build):
    run = subprocess.check_output(['bash', '-c', 'r=$(git -C "$(dirname "%s")" rev-parse --show-toplevel)/bazel-bin/core/'
                                   'core_tests_integration.runfiles; echo "$(dirname "$(readlink -f "$(find "$r"/rules_java++toolchains+remotejdk*/bin/java | head -1)")")";'
                                   ' find -L "$r" -name "*.jar" | sort | tr "\\n" ":"' % ASK], text=True).split('\n')
    jdk, jars = run[0], run[1]
    build_dir = os.environ.get('ASK', '/tmp/ask-lite') + '/' + build
    out = '/tmp/use-cases.plans.%d/' % os.getpid(); os.makedirs(out + 'res')
    os.symlink(U.rstrip('/'), out + 'res/use-cases')
    env = {k: v for k, v in os.environ.items() if k != 'JAVA_TOOL_OPTIONS'}
    here = T + 'java/com/legend/'
    subprocess.check_call([jdk + '/javac', '-proc:none', '-nowarn', '-d', out + 'cls', '-cp', build_dir + ':' + jars,
                           here + 'testing/RecordedAnswers.java', here + 'planner/UseCasesOnEveryDatabaseTest.java'], env=env)
    os.makedirs(U + 'plans', exist_ok=True)
    subprocess.check_call([jdk + '/java', '-Xmx1400m', '-cp', out + 'cls:' + out + 'res:' + build_dir + ':' + jars,
                           'com.legend.planner.UseCasesOnEveryDatabaseTest', U + 'plans'], env=env)


def changes(ref):
    first = set()
    for db in DBS:
        moved = []; total = collections.Counter()
        print('on %s' % db)
        for f in files():
            path = 'core/src/test/resources/use-cases/%s.txt' % f
            try:
                before = recorded(subprocess.check_output(['git', '-C', REPO, 'show', '%s:%s' % (ref, path)],
                                                          stderr=subprocess.DEVNULL).decode('utf-8'))
            except subprocess.CalledProcessError:
                before = {}
            now = recorded(io.open(U + f + '.txt', encoding='utf-8').read()); here = collections.Counter()
            for k, q in now.items():
                answer, _ = on(q, db)
                if k not in before:
                    here['new'] += 1; continue
                was, why = on(before[k], db)
                if was == answer:
                    here['same'] += 1; continue
                here['%s -> %s' % (kind(was), kind(answer))] += 1
                # a lane's moved answer is listed unless the first database's list has the query
                if kind(was) == 'answer' and (f, k) not in first:
                    if db == DBS[0]:
                        first.add((f, k))
                    moved.append((f, k, was, 'known wrong' if why else 'judged, not wrong' if f in JUDGED else 'not judged',
                                  answer, q['query']))
            here['gone'] += sum(1 for k in before if k not in now)
            total.update(here)
            print('  %-28s %s' % (f, ', '.join('%s %d' % x for x in sorted(here.items()) if x[1])))
        print('  %-28s %s' % ('all', ', '.join('%s %d' % x for x in sorted(total.items()) if x[1])))
        print('  answers of %s that moved%s: %d' % (ref, '' if db == DBS[0] else ', not listed above', len(moved)))
        for f, k, was, state, answer, query in moved:
            print('    %s: %s (%s)\n        %s\n        was %s\n        now %s' % (
                f, k, state, query[:160], was.replace('\n', ' ')[:140], answer.replace('\n', ' ')[:140]))


if __name__ == '__main__':
    what = sys.argv[1]
    if what == 'file':
        write(sys.argv[2], sys.argv[3], sys.argv[4:])
    elif what == 'sheets':
        for name, q, note in SHEETS:
            write(name, note, [HERE + q])
    elif what == 'record':
        record(sys.argv[2], sys.argv[3].rstrip('/') + '/')
    elif what == 'plans':
        plans(sys.argv[2])
    elif what == 'ask':
        ask(sys.argv[2], sys.argv[3].rstrip('/') + '/')
    elif what == 'changes':
        changes(sys.argv[2] if len(sys.argv) > 2 else 'origin/main')
