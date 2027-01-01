# What exec keeps open, kept by Commons Pool in exec (2026-12-20)

**Signed off:** the user, 2026-12-23: "All approved", their answer to the ten departures then open; (g) and (l) they had
approved earlier that day ("Yes"). Two numbers they left to the contributor, who settled them the same day: (i)'s wait,
30 seconds, and (k)'s connections, 100.

**Awaiting the owner's ruling:** (f) and (l) as the contributor changed them since, and (m) and (n), new. Each says what
is asked.

Each departure's reasons, the measurements and the tests are in `docs/records/commons-pool-2026-12-20.md`, under the same
letters.

## The problem

`exec.Keeper` pooled by hand: server connections, in-memory databases and database files, each its own policy, and one
sweep thread. One unchecked failure in a driver's `close()` ended the sweep for the life of the process, or lost a place
for good; a failed alive check left a connection open outside the count. A maintained library has closed each of these.

## The rulings it rests on

It changes D35 (one keeper, no library), D27 (how a file is opened, and "never a retry"), D13 (a second before busy), the
server pool's 8 connections (`docs/designs/2026-12-13-server-database-pool.md`), and the core reaching no jar. It keeps
D12's cap of 64 and its idle close of 10 minutes.

The owner's words, 2026-12-23: "Yes", to files opened to write even for a read (they had asked for the read-only
transactions: "we want to lock down read with begin tran read only"), to a clashed write run again, and to the tests that
change with them. "All approved", to the rest, on the condition that a test keeps the library inside `ConnectionPool`
(`ArchitectureTest.theConnectionPoolAloneReachesItsLibrary`), with (i) and (k) for the contributor to decide "with our
facts - and our suggestion and why".

## The approach

1. **One pool, `exec.ConnectionPool`,** over Apache Commons Pool 2.13.1, for every process that runs exec. It knows no
   JDBC: a `Kind` says how a thing is checked and closed, the borrowing session opens it. A database of another client
   declares a `Kind` of its own.
2. **Two shapes.** `CONNECTIONS`: up to 100 a key, 30 minutes each. `DATABASE`: one a key; an in-memory one is lent one
   request at a time, a file or a named one is borrowed only to join it, each request on a connection of its own.
3. **The library pools empty places,** and the borrower opens into one on its own thread, inside its own run. What is not
   kept is closed and its place given back empty, never dropped, so no waiter is left without a wake-up.

## The departures

- **(a)** Exec reaches a jar, `commons-pool2`; no planner, WASM or native build does.
- **(b)** `exec.Keeper` is deleted; the pool keeps what it kept.
- **(c)** A stop ends a waiting borrow by an interrupt, confined to the library's wait: never in a driver's call.
- **(d)** A failure to close a thing given back is dropped: the request's answer is already produced.
- **(e)** A request that waits while another makes the database can be answered busy; the keeper waited out the make.
- **(f)** The cap of 64 is exec's own, beside the library's. *Changed, to rule:* each borrower that opens one closes as
  many as the count is over by, where one closed at a time and the count grew while requests came.
- **(g)** A file is opened once, read-write, and requests on it run at once; a read's transactions are read-only. While
  lite keeps a file it may write, no other program opens it. A session a program's own SQL ran on is never lent again.
- **(h)** A thread that borrows an in-memory database it already holds is refused at once: it would wait on itself.
- **(i)** The wait before busy is 30 seconds (`--busy-wait`), as long as legend-engine waits for a connection: a load or
  a query of 5 to 30 seconds is waited out, not refused. `Retry-After` stays a second.
- **(j)** The evictor's own close can leave one borrower waiting a minute at most; not reproduced.
- **(k)** 100 connections a key, legend-engine's default: at 100k requests a minute of 50 ms each, a key needs about 83.
  `--max-queries` bounds them first on a server.
- **(l)** A write DuckDB refused for a clash is run again, six times at most, 0.3 to 1.3 seconds in all; its transaction
  was rolled back whole. *Changed, to rule:* a clash is told by DuckDB's kind for the error and a closed list of the words
  it opens with, where the ruling said "never by its text": DuckDB gives every failed commit the same kind.
- **(m)** *New, to rule:* a read on a connection to a URL fails once the network has given it nothing for the time its
  run had left when it took the connection, and ten seconds more (JDBC's `setNetworkTimeout`). On a network gone silent
  the driver's cancel never arrives, so the request was never answered and kept its place. D21 stays as it is. Each
  driver's open is bounded by its connector, and `DriverTimeoutsTest` holds every driver to both. To rule: the ten
  seconds, and the two drivers that test names as still waiting.
- **(n)** *New, to rule:* a connection to PostgreSQL, MariaDB or MySQL that has been silent for 10 seconds is asked for a
  sign of life every 5 (TCP keepalive), and is lost after 6 that nothing answers: a read on a dead network fails in
  about 40 seconds instead of at (m)'s bound, and a slow query is not cut, since the server's system answers for it.
  *What it costs:* an outage of more than 25 seconds can now end the queries running through it, which used to finish. A
  connection lost under a query is then the connection's failure, 500 `internal`, not the query's (422) nor a stop's
  (504). To rule: the three numbers, and that answer for every error of SQLSTATE class 08 and for 57P, the codes with
  which PostgreSQL ends a session itself.

## What it will not do

- MongoDB and the HTTP warehouses stay as they are. PostgreSQL's reads are not held read-only.
- (m) bounds a wait to read, never one to write, and only a run its deadline cancels: a server's request, not the load
  command. A request whose client left, or whose server is stopping, frees its place no sooner than its deadline would.
  Over TLS, which PostgreSQL's driver uses wherever the server offers it, the wait is twice the bound: Java's TLS socket
  waits as long again as it closes. A request lost at its start is then answered 20 minutes on, at the default deadline.
  H2 over TCP and Snowflake's login still wait. The bound on a read is shown on PostgreSQL and Trino.
- (n) sees a dead network only under a read that waits. A statement sent into one is the system's to send again, about
  15 minutes on Linux; a server process that hangs on a live machine, or a proxy between, still answers. (m) bounds
  each.
- (l) promises no turns: many clients on one row may run out of tries.

## The proof

- The pool: `CommonsConnectionPoolTest`, `ServerPoolPostgresTest`, `KeptDatabaseIdleCloseTest`.
- Files and clashes: `KeptDuckDbFilesTest`, `SharedDuckDbFilesTest`, `DuckDbClashedWritesTest`.
- (m): `SilentNetworkPostgresTest`, on a real server whose network goes silent; `DriverTimeoutsTest`, every driver on a
  server that accepts and never answers.
- (n): `ServerPoolPostgresTest`, on the socket under a connection and on one lost under a read;
  `SilentNetworkPostgresTest`, the answer a request gets; `DriverTimeoutsTest`, every connector. The packets were
  dropped by hand, on Linux: the record has the numbers.
- Tests that moved or went, for the owner: `KeeperTest` (its cases are the pool's), one case of `RunStopTest` (no run
  waits for a file now), `KeptDuckDbFilesTest` rewritten, `BusyTest`'s default.

## Tier and landing

One pull request, #412: a `core/` review, every per-push lane, and the owner's approving review. (n) is another's, after it,
with a review of its own.
