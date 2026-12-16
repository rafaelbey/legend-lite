# A server database's connections kept between requests, each set up once as it opens (2026-12-13)

**Signed off:** the user, 2026-12-13: "Yes", to the pool rebuilt as described to them: a connection set up once as it
opens (the time zone), a pool for each database and setup, no reset when a connection comes back (its transaction
ended, nothing else), and a connection a program's own SQL (`executeInDb`) ran on closed, not reused ("I think it's
okay if executeInDb is special case that cleans up only if that makes it easier / more simple / less complex"), with
this page updated to match. The first version, which reset each connection with the plan's `DISCARD ALL`, was never
signed off; this one replaces it.

This page is step 6's last part in the serving path's design (`docs/designs/2026-12-11-serving-path.md`, signed off
2026-12-12): "A server database's connections are reused last, once a measured connect cost says so." The plan does
not change, and exec sends no statement the plan does not carry (the charter's A3, unamended).

## The problem
Every request to a server database opens a connection and closes it. PostgreSQL 16 with a SCRAM password login
(`docs/records/serving-path-2026-12-11/results/26-connect-cost.txt`, median of 30):

| | open + `SELECT 1` + close | `SELECT 1` on an open connection |
|---|---|---|
| on this machine | 5.54 ms | 0.09 ms |
| at a 10 ms round trip | 56.2 ms (5.1 round trips) | 10.5 ms (1.0) |
| with TLS, at a 10 ms round trip | 80.9 ms (7.0 round trips) | 10.4 ms (1.0) |

So at a 10 ms round trip, opening the connection costs five round trips, four of them more than the query itself.

A pool brings two dangers.
- **A connection given back carries the last request's state** to the next one. The trial (results/29, case E)
  planted a setting and a temporary table on a connection, and HikariCP 7.0.2 lent them on.
- **A dead connection lent out** (a restarted database, a killed backend), or a request waiting forever for one.

## Where a PostgreSQL setting lives
Three places, each lasting a different time (measured 2026-12-13 on PostgreSQL 16 and PgJDBC 42.7.13, the server's
Java in New York time):
1. **The driver's connect message**, for the connection's life; a reset goes back to it. PgJDBC always sends the Java
   process's own time zone there and overrides one asked for in `options` (`-c TimeZone=UTC` still read New York).
2. **A session `SET`**, until something changes or resets it. `DISCARD ALL` undid a `SET TimeZone='UTC'` made on
   open, back to New York.
3. **A transaction's `SET LOCAL`**, gone when the transaction ends.

## The approach
1. **A connection is set up once, as it opens.** Its target's session statements (`ExecutionPlan.Target#session`, the
   dialect's: PostgreSQL's `SET TimeZone='UTC'`) are sent as the pool opens the connection, outside any transaction,
   so no rollback undoes them (`Sessions.pooled`, `JdbcStatements.setUp`). The connect message cannot carry the zone
   (above), so it is one `SET` a connection, about once each 30 minutes, not one a request. The plan still decides
   the statement; only when it is sent changes, and it is the plan's text as before (A3).
2. **A pool for each database and setup, in the keeper** (`Keeper`, beside the kept in-process databases). Its key is
   the URL and the setup statements (and, since the amendment of 2026-12-15 below, the identity), so every
   connection in a pool was opened that way: nothing is remembered about a connection. The runner sends no session
   statement on a connection that ran it as it opened (`SessionState.openedWith`). The rules are HikariCP's, read in its sources, without its threads:
   - at most 8 connections open for each pool (`Keeper.Limits.connections`);
   - the connection given back last is lent first;
   - one idle for under 0.5 s is lent without a check, and an older one only after `isValid(1)`;
   - a lifetime of 30 minutes, checked when a connection comes back, is taken, or is swept, never during a request.
     HikariCP also takes off a random part, up to a quarter, so that connections opened together are not all reopened
     together. Exec draws no random value (a standing rule, guarded), and ours needs none: a connection retires when
     it comes back, and requests come back at different moments;
   - a connection past its lifetime, one whose transaction could not be ended, and one found dead are closed, and
     their places freed;
   - an idle connection is closed by the keeper's sweep after the keeper's idle time (10 minutes, D12);
   - when all 8 are lent, a request waits up to the busy wait (1 s), then is answered busy. A stopped run ends its
     wait.
3. **A connection given back has its transaction ended and nothing else.** The pooled session rolls back an open
   transaction and sets auto-commit again, JDBC's own acts (`JdbcStatements.endTransaction`). No statement is sent:
   lite's SQL leaves nothing on a PostgreSQL connection but what its transaction held (a staged table is dropped
   within it), and the proof below checks it on lite's own query. The keeper sends no statement.
4. **A program's own SQL closes its connection.** An effect's script (`executeInDb`'s, `ExecutionPlan.Effect#script`)
   is SQL lite did not write and may leave anything. The session is marked (`SessionState.programsOwnSqlSent`), and its
   connection is closed instead of given back. The product's doors refuse a program's own SQL in a read
   (`RawSqlRefusal`), so only the test runner's programs meet this.
5. **The connector says whether it pools and how to connect** (`DatabaseConnector.pooled`,
   `DatabaseConnector.serverAccess`). PostgreSQL's pools, and sets a login timeout of 10 s: without it, a connection
   opened to a host that answers nothing waited past 60 s (trial case C).

**Why not HikariCP.** It is one more jar (9,677 lines) on the serving wall, and each jar there is the user's word. Each
of its pools starts two threads: 13 pools took 26 (case F). Its setup on open (`connectionInitSql`) and its reset of
JDBC's properties are the same ideas as ours, and its rules are copied above.

| Trial case (results/29) | HikariCP | Ours |
|---|---|---|
| A: the database restarted; the next request answered in | 22 ms | 11 ms |
| B: the connection killed; the next request answered in | 6 ms | 16 ms |
| D: a full pool; the waiting request ended in | 1,004 ms | 1,001 ms |

## What it costs
- **Nothing in the plan.** No field, no format version, no SQL; the lean-SQL baseline does not move.
- **One `SET` a connection** instead of one a request, and no reset: on a pooled connection a request sends its query
  and, where it opened a transaction, its end.
- **The driver's statements prepared on the server stay prepared** for the next request on the connection, where a
  reset would have dropped them.
- **A request after a program's own SQL** opens a new connection (5.5 ms here, 56 ms at a 10 ms round trip): only the
  test runner's programs.

## What it will not do
- **Pool no other database yet.** Each comes with its connector's `pooled`, its proof that its SQL leaves nothing on a
  connection, and a test. MySQL and MariaDB likely fit the same way (their drivers take session settings as they
  connect), to be checked. ClickHouse and Trino are HTTP: there is no connection to keep.
- **Pool no connection that carries a credential.** The product refuses those today (`Sessions.openingFor`). When
  credentials come, a pool's key gains the identity.
- **No pool library, no background thread** (the sweep is the keeper's), **no minimum of idle connections, no leak
  detector.**
- **No server flags for the pool's numbers yet,** like the keeper's (8, 30 minutes, 0.5 s, 10 s). The lifetime belongs
  to whoever runs the server, just under their network's own limit, so a `--pool-lifetime` flag is the natural next
  one.

## The proof
`//core:server_pool_postgres_test` runs on an embedded PostgreSQL 16, in the core lane of `//gates:lanes`. It has 10
cases, each on a database of its own but the one that runs lite's query:
1. A connection is set up once as it opens: the time zone is UTC, a rollback keeps it, and two requests on one
   connection send one setup.
2. A connection given back with its transaction open has it rolled back, and is lent as it was opened.
3. A connection a program's own SQL ran on is closed, and the next request gets a new one, without that SQL's setting.
4. Lite's own query, run as the server runs it, leaves its connection as it was opened (auto-commit, the setup's
   setting and the driver's own name, no temporary table), and a second query on it sends no setup.
5. A statement the driver prepared on the server stays prepared for the next request.
6. A connection the server killed is not lent, and the new one is set up as it opens.
7. A full pool answers busy after its wait.
8. A connection past its lifetime is closed when given back.
9. The sweep closes an idle connection.
10. A session opened through exec on a declared PostgreSQL server is pooled and set up by its target; another setup
    gets another pool.

## Tier and landing
Core and exec: the audit's highest tier (xhigh). It lands in PR #276 with the rest of the serving path. (Since the
amendment of 2026-12-15 below: with the PR that builds keeping, layer 4 of the stacked landing, not with #276.)

## Amended 2026-12-15: the key gains the identity, and the pool waits on the one wait

**Signed off:** the user, 2026-12-15: "Sign off yes", to the serving path's end-to-end design
(`docs/designs/2026-12-14-serving-path-end-to-end.md`), which says of keeping "a server database's pool, by the
pool's page, its key gaining the identity", and of the database contract "nothing kept or pooled is lent from one
identity to another". This section records that for the pool; its plan holds the amendment for the user's word with
the PR that builds it (phase 3.2), and it lands with that PR, not with #276.

What changes from the page above:
- **The key is the URL, the identity and the setup** (`Keeper.PoolKey`). The identity is who the pool's connections
  open as, as the connector says it (`DatabaseConnector.identity`): the user its access names, or none of its own.
  No declared connection carries a credential today, so every connector answers none and no pool splits; the key
  holds it so that none is shared when one does. Shown without a database: `KeeperTest`,
  `aConnectionOfOneIdentityIsNeverLentToAnother`.
- **A request waits for a connection in `exec.Wait`,** as for every kept thing: in the order it asked, its wait
  stopped with its run and ended busy after the wait its door named: lite's own HTTP door names the server's
  `--busy-wait`, a second by default, and a request at legend-engine's door waits its turn (the user, 2026-12-15:
  "Everything else is fine", to this as put to them). The pool has no lock, condition or loop of its own
  (`OneWaitGuardTest`).
- **A connection found dead or past its lifetime when taken is closed, and the request opens one in its place.**
  The page said its place was freed and the request took or opened another. The place stays the request's, so it
  does not wait a second time behind requests that asked later. This point was not covered by the sign-off above:
  it is the building PR's own departure from the page as signed (the audit of layer 4, 2026-12-15), put to the
  user with that PR. Ruled, the user, 2026-12-15: "Everything else is fine".

The ten cases of the proof stand as written (`//core:server_pool_postgres_test`).
