"""Compile (EXPLAIN) or run statements on Snowflake over their own tables, in a scratch schema dropped at the end.

usage: bench.py ROUNDS LIMIT_SECONDS THREADS SETUP.sql out.json dir_a [dir_b ...] -- name...
Each dir holds name.sql, one form of the same statement. RUN=1 runs them and compares their answers. The credentials are
the lane's (~/.legendlite/cloud-snowflake.properties); nothing of them is printed."""
import hashlib, json, os, queue, re, signal, sys, threading, uuid
import snowflake.connector

signal.signal(signal.SIGTERM, lambda *a: sys.exit(1))  # the scratch schema goes when a run is cut short
argv = sys.argv[1:]
cut = argv.index('--')
names, dirs = argv[cut + 1:], argv[5:cut]
rounds, limit, threads, setup, out = int(argv[0]), int(argv[1]), int(argv[2]), argv[3], argv[4]
RUN = os.environ.get('RUN') == '1'

props = {}
for line in open(os.path.expanduser('~/.legendlite/cloud-snowflake.properties')):
    line = line.strip()
    if line and not line.startswith('#') and '=' in line:
        k, v = line.split('=', 1)
        props[k.strip()] = v.strip().replace('\\:', ':').replace('\\=', '=')
host = re.match(r'jdbc:snowflake://([^/?]+)', props['snowflake.url']).group(1)
role = re.search(r'role=([^&]+)', props['snowflake.url'])


def connect():
    a = dict(host=host, account=host.split('.snowflakecomputing.com')[0], user=props['snowflake.property.user'],
             private_key_file=props['snowflake.property.private_key_file'],
             private_key_file_pwd=props.get('snowflake.property.private_key_file_pwd'),
             warehouse=props['snowflake.warehouse'], database=props['snowflake.database'],
             session_parameters={'USE_CACHED_RESULT': False, 'QUERY_TAG': 'lite compile probe',
                                 'STATEMENT_TIMEOUT_IN_SECONDS': limit})
    if role:
        a['role'] = role.group(1)
    return snowflake.connector.connect(**a)


def main():
    schema = 'LITE_PROBE_' + uuid.uuid4().hex[:12].upper()
    home = connect()
    c0 = home.cursor()
    c0.execute(f'CREATE SCHEMA "{schema}"')
    res, lock, work = {}, threading.Lock(), queue.Queue()
    try:
        c0.execute(f'USE SCHEMA "{schema}"')
        for stmt in open(setup).read().split(';\n'):
            if stmt.strip().rstrip(';').strip():
                c0.execute(stmt.strip().rstrip(';'))
        for _ in range(rounds):
            for n in names:
                for d in dirs:
                    work.put((d, n))

        def run():
            con = connect()
            cur = con.cursor()
            cur.execute(f'USE SCHEMA "{schema}"')
            while True:
                try:
                    d, n = work.get_nowait()
                except queue.Empty:
                    break
                try:
                    cur.execute(('' if RUN else 'EXPLAIN USING TEXT ') + open(os.path.join(d, n + '.sql')).read())
                    qid, rows = cur.sfqid, cur.fetchall() if RUN else []
                    cur.execute('SELECT COMPILATION_TIME, EXECUTION_TIME FROM TABLE(INFORMATION_SCHEMA.'
                                'QUERY_HISTORY_BY_SESSION(RESULT_LIMIT => 50)) WHERE QUERY_ID = %s', (qid,))
                    c, e = cur.fetchone()
                    rows = sorted(repr([('%.9g' % v) if isinstance(v, float) else str(v) for v in r]) for r in rows)
                    item = [c, e, len(rows), hashlib.md5(''.join(rows).encode()).hexdigest()[:10]]
                except Exception as x:
                    item = [None, None, 0, re.sub(r'\(request_id.*', '', str(x).replace('\n', ' '))[:200]]
                with lock:
                    res.setdefault(n, {}).setdefault(d, []).append(item)
            con.close()

        ts = [threading.Thread(target=run, daemon=True) for _ in range(threads)]
        [t.start() for t in ts]
        [t.join() for t in ts]
    finally:
        c0.execute(f'DROP SCHEMA IF EXISTS "{schema}"')
        home.close()
    json.dump(res, open(out, 'w'))
    best = lambda xs: min((x[0] for x in xs if x[0] is not None), default=None)
    for n in names:
        print(n, {d: (best(res[n][d]), *(res[n][d][0][1:] if RUN or best(res[n][d]) is None else ())) for d in dirs})
    print('compile, s:', {d: round(sum(best(res[n][d]) or 0 for n in names) / 1000, 1) for d in dirs})
    if RUN:
        print('answers differ:', [n for n in names if len({res[n][d][0][3] for d in dirs}) > 1])


main()
