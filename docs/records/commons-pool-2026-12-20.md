# Commons Pool in exec: the reasons, the measurements and the tests (2026-12-20 to 2026-12-23)

The design is `docs/designs/2026-12-20-commons-pool.md`, one page. This is that page as it stood on 2026-12-23, when it
held everything: what the owner ruled on, what the contributor changed since, each marked, and departure (m), added after.
"This page" below means it, and the letters are the same.

A spike on the scratch branch `claude/commons-pool-spike` implements it, and its tests pass (below). It reverses these
of the owner's rulings, each named where it is departed from:
- **D35** (ruled 2026-12-13, "3 - okay": one keeper in exec for files and in-memory databases, no library) and the
  serving path's step 6, which put the server database's pool in that keeper: `exec.Keeper` is deleted, and everything
  it kept is kept in one Apache Commons Pool in exec (departure (b)).
- **D12's cap** (64 things kept at once, the one unused longest closed first) is kept, as a bound of exec's own beside
  the library, never the library's `maxTotal` (departure (f), changed 2026-12-21: it was gone). D12's idle close
  (10 minutes) stays.
- **D27's file holder** (ruled 2026-12-13: "a file kept open across requests, closed when idle, opened read-only where
  lite only reads"): a file is still kept open and closed when idle, and each request still has a connection of its own
  on it, but it is opened read-write for a read too; a read's transactions are read-only instead (departure (g),
  changed 2026-12-23).
- **D27's "never a retry (invariant 4)"**, and with it the three things exec may do beyond sending a plan's statements
  (`docs/TENET_CHARTER.md`, A3): a write that clashed with another write on a DuckDB file is run again, six times at
  most (departure (l), 2026-12-23).
- **D13's wait before busy** (a second; the server's `--busy-wait` since 2026-12-15): 30 seconds by default
  (departure (i)).
- **The server database pool's limit** (`docs/designs/2026-12-13-server-database-pool.md`, signed off 2026-12-13: at
  most 8 connections a pool): 100, legend-engine's default (departure (k), 2026-12-22).
- **The core reaches no jar** (`tools/deps/CoreClosureTest`, "a design change: it is the user's word"): exec reaches
  `commons-pool2` (departure (a)).

**Ruled 2026-12-23, in two answers.** The first was on departures (g) and (l). The owner was asked to approve three
things and answered "Yes":
1. DuckDB files are opened to write, even when lite only reads them (departure (g)). They had asked for its read-only
   transactions themselves: "we want to lock down read with begin tran read only".
2. A write is run again when two clash (departure (l)).
3. The tests change to match: `KeptDuckDbFilesTest`, and the deleted case of `RunStopTest` ("Tests moved, changed or
   deleted", below).

The second was on the ten others, put to them as eight to accept and two to change. They answered "All approved", and
that the contributor should decide the two "with our facts - and our suggestion and why":
- **(a), (b), (c), (d), (e), (f), (h) and (j)** are accepted as written here, on one condition: a test keeps the library
  inside `ConnectionPool` (`ArchitectureTest`), since the owner wants it in exec and nowhere else. It is
  `ArchitectureTest.theConnectionPoolAloneReachesItsLibrary`, run over the product, the test runner and compatibility.
- **(i) and (k)**: the contributor chooses the wait before busy and the connections a server database, and writes the
  choice and its reason here. The measurements are on the pull request (#412). The owner's suggestion is 5 seconds, and
  8 connections with a server setting to raise them. Chosen, 2026-12-23: 30 seconds and 100 connections, the reasons
  under each.

Changed by the contributor since, awaiting the owner's ruling: how a clash is told from another failure (departure (l)),
how the closing past the most kept is shared (departure (f)), how long a read waits on a network gone silent
(departure (m)), and the keepalive that ends most of those waits sooner (departure (n)).

The list of what exec may do beyond sending a plan's statements names the rerun as its fourth case, (d), on the owner's
word of the same day: `docs/TENET_CHARTER.md` (A3), `AGENTS.md` (invariant 3) and its ruling
(`docs/decisions/the-invariants.md`), and `docs/TOTAL_WALL_START_HERE_2026_11_11.md` (§5.5).

Draft PR #410 patches the keeper's sweep (below). If this lands, the keeper and #410's patches go with it; #410 is left
as it is.

**A review of 2026-12-21** (an independent read on Fable at high effort, from the owner's side, not the audit of
record) found a wait with no wake-up on a failed open, threads run out with no cap, a kept file's session carrying a
program's own SQL into the next request, and a thread waiting on itself. Each is fixed here, with a test that fails
without its fix: places are given back empty, never dropped (item 3); the cap is back (departure (f)); a session a
program's own SQL ran on is not lent again (departure (g)); a thread asking again for what it holds is refused
(departure (h)). The one wait left without a wake-up, the evictor's, is departure (j). Its measurements of a file's
one session are in departure (g).

## The problem

`exec.Keeper` holds hand-written pooling. Its third policy, a server database's pool
(`docs/designs/2026-12-13-server-database-pool.md`), is about 240 lines: counting places, an idle deque, waiting
borrowers, an alive check, a lifetime, and the keeper's sweep thread. Its second, the kept in-memory databases, is a
shared make, loans, a separate turn and the same sweep. Its first, the files, is a holder per file, a count of the
sessions on it, a mode switch and a FIFO wait.

On 2026-12-20 a reading of the pool found these failures, each patched by hand in draft PR #410:
- **The sweep thread dies at its first unchecked failure.** One driver `close()` throwing a `RuntimeException` ends the
  thread, and `SWEEPING` is never reset. From then on nothing idle is closed for the life of the process: no pooled
  connection, no in-memory database, no file holder.
- **A place leaks on an unchecked close.** `closeQuietly(c); pool.lost();` has no `finally` in the sweep, in the
  give-back, or where a dead connection is replaced. Each such failure takes one of the key's 8 places for good.
- **A connection outlives its place.** An alive check that fails unchecked frees the place and leaves the connection
  open, outside the count.

Each is a bug class that a maintained pooling library has already closed:
- Commons Pool decrements its counts in a `finally` around `destroyObject`.
- Its evictor swallows a failed destroy and runs again.
- A validation that throws counts as invalid, and the object is destroyed.

Fixing these one at a time means owning a pool implementation. The contributor proposes not to own one.

## The proposal

1. **One pool, in exec: `com.legend.exec.ConnectionPool`.** A final class over one Apache Commons Pool 2.13.1
   `GenericKeyedObjectPool` per kind of thing kept. It knows no JDBC (it imports no `java.sql`).
   - Every process that runs exec borrows from the one pool (`ConnectionPool.PROCESS`): the server, the library, the
     test runner and compatibility, as every process kept things in the keeper on `main`, its sweep a daemon thread as
     the library's evictor is. There is no seam, no install and no second implementation: the server's `Main` is as it
     is on `main`. A test puts a pool of its own in the process's place (`ConnectionPool.use`) and closes it.
   - `borrow(Kind<T>, Key, Opener<T, X>, RunControl)` returns a `Lent<T>`, which offers `held()` and
     `giveBack(reusable)`.
   - A `Kind<T>` is what is kept: a name, a `Shape`, how a thing is asked whether it is alive (`Alive<T>`), and how it
     is closed (`Closer<T>`). It is a constant, declared by the code that opens the thing.
   - `Shape.DATABASE`: one a key, lent one borrower at a time (the borrow is the request's turn), never closed for its
     age. `Shape.CONNECTIONS`: up to the pool's limit a key, each serving at most the pool's lifetime.
   - A `Key` is a list of strings with value equality. A connection's is its URL, identity and opening statements
     (the keeper's `PoolKey`). An in-memory database's is its keeping key (`PlanSessions.projectKey`). A file's is its
     URL alone: every target on a declared file carries its dialect's same session statements (`Targets.of`), which
     the run sends on the session as on any other, so one open file a URL.
   - The `Opener` is the borrowing session's, run on the borrowing thread. Exec sends no statement through the pool.
     The session still ends its transaction before it gives a connection back. Plan, planner and A3 are unchanged.
2. **The kinds.**
   - `Sessions.SERVER_CONNECTIONS`: `Kind<java.sql.Connection>`, `CONNECTIONS`, alive by `isValid(1)`, closed by the
     driver. It is used for every connector whose `pooled()` is true (PostgreSQL).
   - `PlanSessions.SHARED` and `PlanSessions.PROJECTS`: `Kind<Sessions.Session>`, `DATABASE`, alive while the session's
     connection is open (`Sessions.closed`), closed by the session's close. These are a plan's own kept databases and a
     project's databases (the server's road, `PROJECT_DATABASES`).
   - `PlanSessions.NAMED`: a plan's named in-memory database, `DATABASE`, alive while the
     session that made it is open. It is borrowed only to make it or to join it: the request joins with a connection
     of its own (`Sessions.joinKept`) and gives the database back at once, so requests on it still run at once, as on
     the keeper. One the pool closes stays alive while a joined session is open; the next request makes another,
     under a name of its own (`PlanSessions.ATTEMPTS`).
   - `Sessions.KEPT_FILES`: a database file open in this process, read-write (read-only where lite may not write it),
     `DATABASE`, opened by its connector (`DatabaseConnector.keepFile`: DuckDB's, through its C library). It is borrowed
     only to open it or to join it (`ConnectionPool.join`), the shape a named in-memory database has: the request joins
     with a connection of its own (`OpenFile.connect`) and gives the file back at once, so requests on it run at once. A
     file the pool closes stays open while a request is still on it. One that is not there is made by a session that
     writes and refused for one that reads, as on `main`.
3. **The library pools places, not things.** The library makes an empty `Slot`, which costs nothing. The borrower opens
   the thing into it on its own thread, after the library's wait, inside its run.
   - Why: in 2.13.1, `reuseCapacity()` runs `create()` for whichever key has the most waiters, on the thread that freed
     a place, and swallows its failure. It runs after every `invalidateObject`, after a return while borrowers wait
     (`reuseCapacityOnReturn`), and after an eviction run (`reuseCapacityOnMaintenance`). If the factory's `makeObject`
     were the open, a give-back on key A would open key B's connection, or run B's loads, on A's thread, outside B's
     run, and a failed make would be swallowed with its waiter never woken.
   - With empty slots, `reuseCapacity()` opens nothing: it makes an empty slot that a waiter takes and opens into on its
     own thread. So both reuse flags are on. The one on eviction matters: the evictor can drop a slot that a borrower
     had just polled (its `allocate()` refused while the slot was under test), and that borrower then parks with no
     place coming; the reuse after the eviction run makes it one, if the borrower parked by then (departure (j)).
   - A thing given back not to be kept is closed on the giving thread, and its slot given back EMPTY (`returnObject`),
     never dropped. A dropped slot (`invalidateObject`: `destroy`, then `reuseCapacity()`) is made again only for a key
     with a borrower already parked (`getTakeQueueLength() > 0`). A borrower whose `create()` was refused (the key's
     `createCount` at its most) but which had not yet parked in `pollFirst(timeout)` is in no queue, and parked with no
     slot coming, until the evictor's next run (the Fable review of 2026-12-21, must-fix 1: two reads of a missing file
     hung, and about one failed open in two thousand was answered busy). A slot given back wakes a key's waiter
     whether it is parked or about to park: the idle deque itself is what it waits on.
   - The cost, for connections: an empty slot given back is lent first (the idle deque is LIFO), so a borrower may open
     a connection while a live one sits idle behind it. One more open, never a wrong answer; the live one is closed
     when idle. For the `DATABASE` kinds, one slot a key, there is no such case.
   - A failed open's slot is given back empty the same way. For an in-memory database, that means the request that
     waited is woken and makes it in its turn, as the keeper did.
   - A slot found dead or past its lifetime in `validateObject` is emptied, and the borrower opens a new thing into it.
4. **The direction for many databases.** A connector names a `Kind` for what it opens (alive, close) and an opener. A
   connector with a client of its own (MongoDB, an HTTP warehouse client) would declare a `Kind<ItsClient>` and keep the
   same pool mechanics.
   - A test proves it with a source of no JDBC at all (`CommonsConnectionPoolTest.Handle`): the pool reuses, checks,
     closes and evicts it by its kind alone.
   - `DatabaseConnector.pooled()` stays a boolean, and exec names the JDBC kind. A connector method returning
     `Kind<java.sql.Connection>` would put `java.sql` in `PostgresConnector`, which is not a chartered JDBC class
     (ArchUnit F1.3).

### The keeper's rules, as library settings

| The keeper (`main`) | `ConnectionPool` |
|---|---|
| a server database: 8 connections a key, lent and idle together | `CONNECTIONS`: `maxTotalPerKey` 100, `maxIdlePerKey` 100, `minIdlePerKey` 0; departure (k) |
| an in-memory database: one, lent one request at a time (`Sessions#lent`'s turn) | `DATABASE`: `maxTotalPerKey` 1, `maxIdlePerKey` 1; the borrow is the turn |
| a named in-memory database: made once, joined by many sessions at once | `DATABASE`, borrowed to make or join it, given back at once |
| a file: one holder, many sessions beside it; a write waits for read-only sessions to drain; reads join a read-write holder | `DATABASE`, borrowed to open or join it, given back at once: one open file, read-write, a connection a request; departure (g) |
| no bound across keys for connections; 64 kept things for files and databases (D12's cap) | `maxTotal` -1 for every kind, so the library's `clearOldest` never runs; the cap is exec's own (`ConnectionPool.capped`, `Settings.most`); departure (f) |
| the most recently given back is lent first | `lifo` true |
| waiters served in the order they asked | `fairness` true (a fair lock on the key's idle deque) |
| a connection idle more than 500 ms: asked `isValid(1)` before it is lent; a dead one closed and replaced | `testOnBorrow`; `validateObject` skips the check within 500 ms of a give-back, empties a dead slot, and the borrower opens again |
| an in-memory database: a dead one (connection closed) made again | `validateObject` asks the kind every borrow; a dead one emptied and made again by the borrower |
| a connection past its 30-minute lifetime: closed when given back or found idle | checked in the give-back, in `validateObject` and in the eviction policy (`Expired`) |
| idle 10 minutes: closed by the sweep, every minute | the evictor: `minEvictableIdleDuration` 10 min, `timeBetweenEvictionRuns` 1 min, `numTestsPerEvictionRun` -1 |
| idle files closed now, for a test that deletes its file (`Keeper.releaseIdle`) | `ConnectionPool.closeIdle(KEPT_FILES)`: each idle file borrowed at once, closed, its slot given back empty; behind the same `Sessions.releaseKeptFiles` |
| given back reusable: kept; else closed (a spoiled database: never lent again, closed with its last loan) | `returnObject`; else the thing closed and its slot given back empty (`returnObject`), never dropped |
| busy after the door's wait (`RunControl.busy`) | `borrowObject(key, busy)`; the library's timeout becomes `com.legend.error.Busy`, in the keeper's words for each shape |
| a wait stopped with its run | see departure (c) |
| JMX | off (`jmxEnabled` false) |

## Departures for the owner to rule

- **(a) Exec reaches a jar.** `commons-pool2` 2.13.1, Apache-2.0, one jar with no required dependency (its POM's cglib
  and asm are optional, for proxies lite does not use). Its sha256 was computed from the jar whose sha1 matched Maven
  Central's published one. `//core:exec` depends on it, so every program that runs exec carries it: the server, the
  library's consumers, the test runner and compatibility. No WASM or native target reaches exec. `CoreClosureTest`'s
  `coreReachesNoJarAtAll` becomes `coreReachesNoJarButThePool`, with a dated note; the planner still reaches none.
- **(b) The one keeper is deleted (D35).** `exec.Keeper` goes: its three policies, its sweep thread, its `Limits` and
  its cap. What it kept is kept by the pool. Its helpers that are not pooling move to their one user,
  `DuckDbConnector` (`engineMemory`, `spillFolder` and the spill counter). `exec.Wait` stays (a kept session's turn and
  the system catalog's turn use it).
- **(c) A stop ends a waiting borrow by an interrupt, confined to the library's wait.**
  - The library's wait ends only when a slot comes back, at its timeout, or by an interrupt. `exec.Wait` instead reads
    the run's control every 100 ms and keeps a thread's interrupt.
  - The borrow registers a watch on the run's control for the wait alone, so the run's stop (`cancelOpen`, under the
    control's lock) interrupts the waiting thread.
  - The watch is closed under that same lock before the flag is cleared, so no interrupt can reach the thread
    afterwards. That matters because an interrupt reaching a driver's NIO channel closes it.
  - Opens happen after the wait, outside the watch. Inside `borrowObject` the library still runs the kind's alive check
    and close on the borrowing thread, so the stop interrupts the thread only while it is not in one of those:
    - the factory marks the thread as in a driver around each (`Waiter`, under its lock);
    - a stop that arrives then only marks the borrow stopped;
    - an interrupt the stop made just before the thread entered is cleared on entry.
  - Once the stop has come, the borrow waits no more:
    - a stop that arrives during an alive check or close interrupts the thread as it leaves, so the library's next wait
      ends at once;
    - an idle thing is lent without its alive check;
    - the borrow then gives the slot back as it is and throws the run's `Stopped`, before any open.
  - A stop made before the borrow refuses it at once: `RunControl.watch` throws the run's `Stopped` on a stopped
    control, and on a timer-less control whose bound has passed.
  - The server's transport stops a run through `cancelOpen` (`Runs.stop`, the deadline timer's too), so a borrow sees
    each stop. Some server routes run under a control with no timer, whose bound (a connection's query timeout) only
    the run's thread reads from the clock (`ProductRun.onProjectDatabases` without a control, `ProgramRunner.run`). For
    those, the library's one wait is bounded by the time left to the bound (`RunControl.untilBound`, a new accessor in
    `//base`), and a timeout that finds the bound passed throws the run's `Stopped` for its deadline, not `Busy`. A
    stop by `mark` alone, with no `cancelOpen`, would still not end the wait; nothing in `main` does that.
  - While a borrow waits, `cancelOpen` answers true (its watch counts as open), so `Runs.stop` repeats the cancel at
    50, 150, 350 and 750 ms. Each repeat signals the waiter again, which is harmless.
  - A borrow bounded by the busy wait alone was rejected: the door's busy wait can be up to an hour
    (`LONGEST_BUSY_WAIT`), and a stop must not wait that long.
  - An interrupt from elsewhere does not end the wait; it is kept, as `exec.Wait` keeps it.
  - The stopping thread only signals, as D21 rules.
- **(d) A give-back never fails the request.** By then the answer is produced. On `main`, an unchecked exception from a
  driver's `close()` escapes `Borrowed.giveBack` into the session's close. Here it is dropped.
- **(e) Busy can arrive while another request makes the database.** On the keeper, a request waits for another's make
  with no busy bound (a make is as long as its loads), then waits its turn bounded by the busy wait. In a pool of one,
  the make happens while the maker holds the slot, so the two waits are one, bounded by the busy wait. This holds for
  a named database too, whose make the keeper never answered busy. At lite's own door (30 s by default, departure (i)), a request arriving during
  a long load is answered 503 `busy` and asks again. At legend-engine's door, which names no busy wait, nothing
  changes.
- **(f) D12's cap, kept outside the library.** Changed 2026-12-21; until then there was no cap. The Fable review
  measured what none costs (must-fix 2, on a 16-core macOS machine, N requests on N in-memory DuckDB databases, each
  ended): 64 kept, 5,082 threads and 563 MB; 200 kept, 15,826 threads and 1.5 GB; 400, `OutOfMemoryError: unable to
  create native thread` (macOS's 16,384 threads a process). A project database's key hashes its model's loads, so each
  edited model is a new key.
  - The bound is the keeper's: at most `Settings.most` (64) things of the `DATABASE` kinds kept at once, lent or idle;
    when a borrower opens one more past it, the idle one unused longest is closed (borrowed at once, emptied, its slot
    given back empty, never dropped), and one lent meanwhile is passed over. Where every one is lent, more stay kept
    until one is not: no request is refused for the count. Connections are outside it, as on the keeper.
  - Each borrower that opens one takes on, in one step, what the count is over by, and closes as many before it goes on,
    so closing keeps pace with opening; what it could not close, every other one lent, is counted again for the next
    that opens one. Changed by the contributor on 2026-12-23, awaiting the owner's ruling: until then one borrower
    closed at a time and the others went on, and the independent review of that day measured the count growing for as
    long as the requests came. In-memory DuckDB databases, each request on a new key, the most 64, 16 cores, the count
    read each second for six seconds:

    | requests at once | one borrower closes at a time | each closes what it is over by (taken) | the keeper, on `main` |
    |---|---|---|---|
    | 16 | 211 rising to 547, still rising | 64 to 73 | 54 to 61 |
    | 8 | 140 to 217 | 64 to 67 | |
    | 4 | 64 to 68 | 64 to 65 | |

    In those six seconds 16 requests at once opened 658 databases, 5,375 and 4,849. The price is where a database costs
    nothing to open or close, measured 2026-12-21, 1,000 databases in use on 64 threads, the most 64, against the same
    run with the most never reached (the machine loaded, so only the same run's numbers compare; the last row
    2026-12-23, when the row above it gave 31,797 and 32,629):

    | how the closing is shared | requests a second (uncapped) | median borrow | worst borrow |
    |---|---|---|---|
    | every borrower closes at each open (the keeper's shape) | 2,519 (54,307) | 23 ms | 170 ms |
    | one borrower closes until under the most | 35,885 to 47,935 (55,085 to 69,862) | 1.2 to 1.4 µs | 1.3 s |
    | each borrower closes its share, each one claimed | 19,224 to 23,452 (58,156 to 69,881) | 1.3 to 1.5 ms | 7 ms |
    | one borrower closes at a time, no more than the count was over (taken until 2026-12-23) | 39,134 to 43,173 (47,623 to 53,593) | 1.3 to 1.4 µs | 160 to 200 ms |
    | each borrower closes what the count is over by, taken on in one step (taken) | 14,368 to 17,554 (48,874 to 51,198) | 1.6 to 2.0 ms | 7 to 54 ms |

    Rerun on a quiet machine (2026-12-22, load 4 to 10), the row taken until 2026-12-23: 27,062 to 43,158 requests a
    second against 52,881 to 66,608 uncapped (46 to 65%), the borrow 1.3 to 1.4 µs at the median and 14 to 21 µs at
    the 99th percentile, but 15 to 39 ms at the 99.9th and 165 to 218 ms at worst, where uncapped it was 2 to 11 ms.
    So the cap still adds a tail where more databases are in use than the most. Thirty-two keys on the same 64
    threads, never over the most but two threads to a key, reach 45 ms at the 99.9th percentile and 140 to 158 ms at
    worst: the tail is likely threads parking and waking while they wait, which the cap's closing adds, but this is
    not shown.
  - Not the library's `maxTotal`, which stays -1: with a bound, its `create()` runs `clearOldest()`, which closes
    15% + 1 of all idle things, even for a borrower waiting on a busy key; with every thing lent, it refuses the
    borrower as busy, where the keeper never refused for the count.
- **(g) A kept file is opened once, read-write, and each request joins it with a connection of its own (D27).** Changed
  2026-12-23: proposed on the pull request from the owner's side, and ruled the same day (above). Until then this page
  lent one read-write session a file to one request at a time.
  - As on the keeper: the file stays open between requests (not opened once a request: the case that HOMEWORK 15 (c)
    found refusing "Unique file handle conflict", and against which `knee/runs.txt`, run 5, measured 13 to 36% more
    queries a second with it kept) and is closed when idle; requests on it run at once, each on a connection of its own,
    closed with the request, so nothing one leaves on its session reaches the next; none is answered busy for the file;
    a file that is not there is made by a write and refused for a read.
  - What changes from the keeper: the file is open one way, read-write, for a read too. DuckDB holds "read-only or
    read-write" for the whole open file, not for a connection, so the keeper, which opened a file read-only for its
    reads, had to wait for every read to end before a write could open it again, the reads that came meanwhile waiting
    behind the write. Now no request waits for another.
  - What it gives up, for a file lite may write:
    - While lite keeps it (until 10 minutes idle), no other program opens it. On the keeper another program could read a
      file lite had only read, if it asked for read-only (the round 9 audit's should-fix 1).
    - While another program has it open, even only to read, lite cannot open it: the request fails in DuckDB's words
      ("Could not set lock on file"). On the keeper a read succeeded beside a program that only reads.
    - A file lite may not write (its permission, a read-only mount) gives up neither: it is opened read-only, decided
      as it is opened (`Files.isWritable`), any program reads it beside lite, and a write to it fails. That is how a
      file is shared with other programs. A process run as root may write any file its mount lets it, so there it is
      the mount that says so. In a folder lite may not write, the file is read and a write fails at its commit (DuckDB's
      write-ahead log).
  - A read is held to reading by its transactions, since the file no longer does it: a reading request's connection
    begins each with `BEGIN TRANSACTION READ ONLY` (`DuckDatabase.connect(true)`), one for each statement in auto-commit,
    and DuckDB refuses it any change to the file ("transaction is launched in read-only mode"). What a read makes of its
    own still works: a temporary table, a setting, a pivot, an exported file (each tried on 2.0.1). This guards against
    lite's own mistake, a plan that says it reads and changes something; it keeps no user out of anything. PostgreSQL
    has the same command, so its reads could be held the same way: proposed, not done here.
  - Two writes at once may clash: departure (l).
  - Not taken:
    - One session a file, lent in turn (this page until 2026-12-23): one long read held up every other request on its
      file (Evidence, "Requests sharing one open file").
    - A read/write lock around connections of each request's own (the contributor's spike, 2026-12-22): its reads run at
      once and no write clashes, but a write waits for the reads before it, and every write pays for two openings of
      the file. It keeps a file readable by other programs between writes, which this gives up.
    - Kept read-only until a write, as on the keeper: the wait above.
    - One engine for every file, each attached to it, which shares DuckDB's threads and memory between files, and
      DuckDB's own server (Quack), which would let other programs in: each a bigger change, neither ruled out later.
  - A session a program's own SQL ran on (an effect's script, `executeInDb`'s) is closed as its request ends, never lent
    again, as a server database's pooled connection is (the Fable review of 2026-12-21, should-fix 5). For a file that is
    every request's connection; for a kept in-memory database (`Sessions.Lent`), the next request makes the database
    again, its loads run again, where the keeper lent it on.
- **(h) A run that borrows one in-memory database twice, on one thread, is refused at once.** (It said "or file" until
  2026-12-23: with (g) a request holds a file only while it connects to it, so a run may hold two sessions on one file,
  as on `main`.) The keeper's turn on an in-memory database is reentrant for a thread; the library's slot is not, and
  the second borrow would wait on itself, with no bound where the door names no busy wait (the Fable review of
  2026-12-21, should-fix 6). The pool records which thread each `DATABASE` key is
  lent to, cleared at its give-back on whatever thread gives it back, and refuses that thread's second borrow at once,
  a defect (`IllegalStateException`), naming the kind and the key. A probe on 2026-12-20, before files and named databases moved to the pool, planted a throw
  where a run would re-take its own turn through `Sessions#lent`, and ran `//core:core_tests_exec`,
  `core_tests_server`, `core_edge_tests`, `core_tests_integration` and `core_tests_planner` (3,403 tests): none did.
  With files and named databases on the pool, the suites run locally pass with no hang (below); compatibility's suites,
  the corpus, the engine runner and PCT are not run locally for it. If a run ever does, it fails at once, naming the
  defect.
- **(i) The wait before busy is 30 seconds by default (D13: a second).** Proposed by the contributor on 2026-12-20, and
  their choice on 2026-12-23 (above).
  - Why 30, and not the 5 suggested: what is waited for is a kept in-memory database, lent to one request at a time and
    made with its loads by the first, or a server database whose 100 connections are all lent; since (g) nobody waits
    for a file. A load or a query ahead that takes from 5 to 30 s is work that ends, and a request behind it is served
    at 30 where at 5 it is refused and asks again. It is also how long legend-engine waits for a connection
    (departure (k)).
  - What it costs: a request that waits keeps its place among the server's `--max-queries`, for up to 30 s where it was
    a second, so enough of them on one held database keep requests on others out, and a client may wait 30 s for its
    503. A deployment that would rather refuse sooner sets `--busy-wait`.
  - It is still the server's `--busy-wait`, 0 to 3600 seconds; legend-engine's door names none and waits its turn. The
    503's `Retry-After` stays 1 second, as on `main`, but is now the door's own constant (`LiteV1Api`'s busy answer),
    not the wait: tied to it, a client that had waited 30 s would have been told to wait 30 more.
    `com.legend.error.Busy` no longer carries a retry time.
  - `BusyTest` checks the default is 30 and runs its server with a wait of two seconds, its answer still
    `Retry-After: 1`; three exec tests no longer assert that the refusal carries the wait (`CommonsConnectionPoolTest`,
    `KeptSessionTurnTest`, `WaitTest`).

- **(j) The evictor's close can still leave one borrower without a wake-up, for one evictor period at most.** The
  evictor drops the slots it closes (`destroy`, then `reuseCapacityOnMaintenance`), and the library makes a slot again
  only for a borrower already parked. A borrower on that key whose `create()` was refused while the slot was under the
  evictor's test, and which had not parked when the run ended, waits until the evictor's next run (a minute), or is
  answered busy at lite's door's wait if that comes first. It needs a key idle for the idle close (10 minutes) and a
  borrow on it within the evictor's few instructions; not reproduced. With no evictor (`evictEvery` zero: tests only)
  and no busy wait, it would not end. Every other close gives the slot back empty: a give-back, the cap and
  `closeIdle`. Closing idle things without the library's evictor would end it; the owner accepted it as it is.
- **(k) A server database's key holds up to 100 connections (main: 8).** Proposed by the contributor on 2026-12-22, and
  their choice on 2026-12-23 (above). `Settings.DEFAULT.connections` is 100, legend-engine's default pool size
  (`DataSourceSpecification`: `legend.relational.maxPoolSize`, 100, read in the pinned legend-engine sources; one
  Hikari pool for each data source, identity and credential type, `minimumIdle` 0, a 30 s wait for a connection, and
  no bound across pools, as here).
  - Why: a key needs about its request rate times its query's time in connections. At legend-engine's 100k requests a
    minute, a database taking most of them at 50 ms a query needs about 83; on 8, the rest wait their turn and are
    answered busy after the 30 s wait.
  - Why not the 8 suggested, with a server setting to raise it: a deployment at legend-engine's rate would have to know
    of the setting and set it, where legend-engine's own default serves it; and 100 was nowhere slower than 8 once
    repeated (Evidence, "At 100 connections a key"). No setting is added: on the server `--max-queries` already bounds
    the connections in use.
  - What bounds it before 100: on the server, `--max-queries` (the requests that run a query at once, the machine's
    processors by default, 4 at least), since a request holds one connection of a key at a time; the 100 is reached
    only where it is raised, as its help says to where queries run on another machine. In a process that embeds exec
    with no server, nothing but the 100.
  - Idle ones still close after 10 minutes, so a key that was busy once does not keep 100 open.
  - The database's own limit is not read: PostgreSQL's `max_connections` defaults to 100, so one lite process can take
    all of a PostgreSQL's connections on one key, and processes past it are refused at the open (`too many clients`),
    an open's failure, not busy. legend-engine is the same.
  - No test asserted 8: they read `Settings.DEFAULT.connections()` or set their own. The contention measurements
    below were made on 8 connections a key and stand as made; the same cases at 100 are measured beside them
    (Evidence, "At 100 connections a key").

- **(l) A write that clashed with another on a DuckDB file is run again, six times at most (D27's "never a retry";
  charter A3).** Proposed 2026-12-23 with (g), and ruled with it the same day (above).
  - DuckDB makes no write wait for another: where two transactions change one row, it refuses the second ("Conflict on
    update!"), as its statement runs or at its commit. On `main` the client gets that refusal. DuckDB's documentation
    says what to do with it: "A common workaround when a transaction conflict is encountered is to rerun the transaction"
    (https://duckdb.org/docs/2.0/connect/concurrency).
  - What is run again: a plan that changes its database, from its start, when DuckDB refused it for a clash
    (`Statements.clashed`). Nothing else is: not a read, not another failure, not a transaction its caller holds (the
    test runner's).
  - How a clash is told: by DuckDB's kind for the error and the words it opens with (`DuckException.clash`). Changed by
    the contributor on 2026-12-23, awaiting the owner's ruling: as ruled, it was "told by DuckDB's own kind for the
    error, never by its text".
    - The kind alone takes other failures for a clash. DuckDB 2.0.1 gives every failed COMMIT the one kind
      (`TransactionContext Error: Failed to commit: ...`), whatever failed it, and names the cause only in its words
      (each tried): a write-ahead log it may not open, or one past a file size limit. Such a write was run seven times
      before the same error.
    - So the words are matched against a closed list, by how they begin: `Conflict on`, `Transaction conflict:`,
      `Catalog write-write conflict`, `Attempting to modify table` (another transaction altered or dropped it) and
      `PRIMARY KEY or UNIQUE constraint violation:` (another transaction took the key). Anything else is no clash and
      fails at once, as on `main`. Two connections were set against each other in 23 pairs of changes, each in both
      orders: the list holds every refusal of that kind they met, but for an index made beside an open update.
    - If a later DuckDB words one differently, a clash it no longer knows is refused, never a failure run again, and
      `DuckDbClashedWritesTest` fails.
  - Why nothing is applied twice, or told twice: the plan is one transaction and was rolled back whole, its answer is held
    until its commit, and a product plan carries no SQL of the program's own (`executeInDb` is refused by name).
  - The bound: a pause before each, doubling: 5 to 20 ms before the first, 160 to 640 ms before the sixth, 0.3 to 1.3 s
    in all, stopped with its run. Where in that range is the run's own, from its id, so that two writes which clashed do
    not meet again (exec draws nothing at random). A write still clashing then is refused in DuckDB's words, as on
    `main`.
  - What it does not promise: turns. Under many clients on one row a write may run out of tries (Evidence, "Requests
    sharing one open file"), where one session lent in turn refuses none.

- **(m) A read on a connection to a URL is bounded by its run's deadline, and each driver's open by its connector.**
  Asked for on the pull request from the owner's side, 2026-12-23; how it is done is the contributor's, awaiting the
  owner's ruling.
  - Why: on a network that carries nothing and closes nothing, the driver's cancel never arrives, and the run's thread
    waits in the driver's read with no bound. The request passes its deadline unanswered and keeps its `--max-queries`
    place. `main` has it too.
  - What is done: where a run takes a connection to a database a URL reaches, a read that gets no byte for as long as the
    run has left, and ten seconds more, fails (`Sessions.readsBoundedByTheRun`, JDBC's `Connection.setNetworkTimeout`),
    and the driver closes the connection. The run was stopped at its deadline, so the request is answered as stopped; its
    place is free, and the pool closes the connection rather than keep it. The driver's own bound is put back as a
    connection is given back, and is never made longer: Trino's is two minutes.
  - On a network that works the cancel ends the read first, so the bound ends nothing a stop would not have. It is set
    only for a run whose timer cancels it (`RunControl.untilCancelled`): a run that reads the clock itself never
    cancels a statement, and the bound would end one that is only slow.
  - D21 stays as it is: no other thread touches the connection.
  - What it replaced, 2026-12-23: the transport closing a stopped run's connections ten seconds after the stop, from
    another thread (JDBC's `abort`). That freed the place of a client that had left sooner, but took a list of held
    connections, a change to D21, and cut a healthy run still committing ten seconds after its stop. It was said here to
    cover a file's bytes; only the server stops a run, and it runs no load, so it never did.
  - What others do when a cancel gets no answer, each read in its source or its documentation, 2026-12-23:
    - SQL Server's JDBC driver has `cancelQueryTimeout` for a connection "silently dropped": it closes the connection
      that long after `queryTimeout` (off by default;
      https://github.com/MicrosoftDocs/sql-docs/blob/live/docs/connect/jdbc/setting-the-connection-properties.md).
    - Npgsql sends the cancel, waits `Cancellation Timeout`, 2 seconds by default, then breaks its connection
      (`NpgsqlConnector.PerformUserCancellationUnsynchronized`).
    - pgx sets a deadline on the socket when the caller's context ends (`pgconn.DeadlineContextWatcherHandler`).
    - HikariCP calls `abort` on the connections in use only as the pool shuts down (`HikariPool.abortActiveConnections`).
    - legend-engine calls `Statement.cancel` alone.
  - Why not the driver's own setting, PostgreSQL's `socketTimeout`: one number for every read of every run, so it would
    have to be the longest deadline, and it would end a run that nothing cancels.
  - How long it takes. The bound counts from the last byte, so a read that starts late waits all of it past the deadline.
    Over TLS it is waited twice: Java's TLS socket, as the driver closes it, reads once more for as long
    (`SSLSocketImpl.bruteForceCloseInput`), and PostgreSQL's driver uses TLS wherever the server offers it. At the default
    deadline of 10 minutes, a request whose network is lost at its start is answered after about 10 minutes, or 20 over
    TLS; one lost just before its deadline, after about 20, or 30. The transport's close, which it replaced, took 10 in
    each.
  - What it does not cover: a request whose client left or whose server is stopping ends no sooner than that; a wait to
    write; the load command, which has no deadline; MongoDB's sessions, which hold no JDBC connection.
  - Tried on PostgreSQL 17 with a bound of 3 seconds: a read on a silent network ended at 3.0 seconds, and over TLS at
    6.0, the connection closed and its rollback failing at once; a query of 6 seconds on a network that works ended at
    3.0, which is why the bound follows the deadline; a file's bytes being written did not end within 12.
  - Every driver as its connector configures it, on a server that accepts and never answers (`DriverTimeoutsTest`):
    - PostgreSQL's login ends at 10 seconds, as before. MariaDB's and MySQL's now does too; it was the driver's 30.
    - MongoDB's first command ends at 30 seconds, its connector's bound on finding a server. A read of its own lost after
      that is not bounded.
    - Trino opens without asking its server; its first query ends at 30 seconds, since its driver reads the bound between
      attempts of that length.
    - H2 over TCP waits: its driver ignores `setNetworkTimeout`, and its own `NETWORK_TIMEOUT` is for a connection's whole
      life. The test names it.
    - Snowflake's login waits past a minute, with `loginTimeout` set too; with `HTTP_CLIENT_SOCKET_TIMEOUT` at 10 seconds
      beside it, it ends at 21. That one bounds every read of the driver's, so it is to be set once run on an account. The
      test names it. No request to the server signs in to Snowflake today (`Sessions.openingFor`).
    - A new database does not compile there until its row says how its server is reached, and a connector that begins to
      open one fails until it does.
  - MariaDB's and MySQL's bound on a read was read in their driver (the socket's own timeout), not run on a silent
    network.
  - `SilentNetworkPostgresTest`: two requests that hold every place, the network silent under them, each answered 504, the
    next request on another road answered while it is still silent. `ServerPoolPostgresTest`: a transaction's end and a
    setup each end, neither connection kept, and the bound of one run is gone for the next.
- **(n) A connection to PostgreSQL, MariaDB or MySQL is kept alive, so a read on a dead network fails in seconds.** The
  contributor's, 2026-12-23, awaiting the owner's ruling.
  - Why: (m) counts from the last byte, and a server at work on a long query sends none, so it cannot be shorter than the
    longest run. A read lost at its start waits 10 minutes at the default deadline, 20 over TLS. TCP keepalive tells the
    two apart: the server's system answers it, however long the query.
  - What is done: 10 seconds without a byte and the connection is asked, then every 5, and after 6 that nothing answers
    the system fails the read (`DatabaseConnector.ASKED_AFTER`, `ASKED_EVERY`, `UNANSWERED`). The three numbers are
    proposed by the contributor. Linux's own are 2 hours, 75 seconds and 9. PostgreSQL's driver leaves it off; MariaDB's
    turns it on with the system's times, so it asked nothing for 2 hours.
  - MariaDB's driver, MySQL's too, takes the three as properties. PostgreSQL's takes only on or off (`tcpKeepAlive`), so
    its sockets are made by a class of exec's that sets them (`KeepAliveSockets`, its `socketFactory`). Both are needed:
    without `tcpKeepAlive` the driver turns it off on the socket it was given, and that read, or one with `tcpKeepAlive`
    alone, was still waiting at 100 seconds.
  - Measured on one connection, on Linux (Ubuntu 24.04, PostgreSQL 16, the runner's MySQL), packets dropped both ways by
    `iptables` a few seconds into a query, from the drop, with 3 unanswered, where 6 waits 15 seconds more:

    | The read | With keepalive | As before |
    |---|---|---|
    | PostgreSQL | failed at 22.0 s | still waiting at 100 s |
    | PostgreSQL, TLS | failed at 22.5 s | not run |
    | MySQL | failed at 20.8 s | still waiting at 65 s |
    | MySQL, TLS | failed at 22.3 s | not run |
    | A healthy 60 s query (PostgreSQL, its TLS, MySQL) | answered | |

    Over TLS the close took no time, where (m)'s is waited twice: the socket has failed already.
  - **Why 6: what it costs a healthy query.** `main` sends nothing while a query runs, so a network that goes out under
    one and comes back loses nothing. With a keepalive, an outage longer than its questions span (5 seconds times one
    less than their number) ends queries that were well. Measured through lite's server on PostgreSQL, 40 queries of 90
    seconds for each case, begun over 10 seconds:

    | Unanswered | A dead read failed at | No query lost in an outage of | Lost in a longer one | At 20 % of packets lost each way | At 30 % |
    |---|---|---|---|---|---|
    | 3 | 16 to 26 s | 9 s | 14 at 14 s, 38 at 20 s | 9 | 17 |
    | **6** | 31 to 41 s | 24 s | 10 at 28 s, 33 at 34 s | 1 | 2 |
    | 10 | 52 to 61 s | 44 s | 8 at 48 s | 0 | 0 |
    | `main` | at (m)'s bound | 30 s, the longest tried | none | 0 | 0 |

    `main`'s row is from a run of 70-second queries. At 10 % of packets lost, 3 unanswered lost 1 of 40 and 6 none.
  - Under load, `main` beside this change with 3 unanswered, on a runner of 4 cores:
    - 100 clients asking short queries, three rounds each: 794 to 1,027 requests a second on `main`, 918 to 941 here,
      none failed; the rounds differ by more than the two do. 100 connections opened at once: 0.31 s and 0.32 s (the
      median of 20).
    - The network dropped under 60 running queries and 40 idle connections to one database, `--run-deadline` 60 seconds:
      the 60 were answered at 21 seconds here, 65 on `main`. A second database went on being answered in both, none
      failed. A request that came for the lost one ended in 10 to 11 seconds in both, by the open's own bound. All 100
      asked once the network was back were answered, and neither server held more descriptors than before.
  - What the request gets, where its answer has not begun: 500 `internal`, the connection's failure, not 504. One whose
    rows are on their way ends as any failure in the middle does. The pool closes the connection rather than keep it.
  - *To rule, with the numbers:* PostgreSQL's driver raises a plain `SQLException` with SQLSTATE 08006 for a lost
    connection, and lite read only JDBC's own types of that class, so it answered 422 `data`, as if the query were at
    fault. The class is now read by its code too (`RaisedErrors.lost`). It holds for every error of class 08 on every
    driver, however the connection was lost, and for the few of that class where it was not: a protocol violation, 08P01.
    It holds too for the five codes that begin 57P, with which PostgreSQL ends or refuses a session: a server stopped or
    restarted under a query sends 57P01, which was told as the query's (found by the independent review of #475). A
    57P01 can also reach a session that goes on: a parallel worker an administrator ended, or a function that raises the
    code itself. Only the answer changes there: the pool asks the connection whether it is alive, never the code. A
    cancelled query, 57014, stays the query's, and so do 25P03 and 25P04, a session ended by a time limit set on it.
  - MariaDB's driver raises JDBC's own type (SQLSTATE 08000), so its kind was right already. Lite then asks the session
    for a raise it may hold; that fails on a closed connection and is kept beside the first error, which stands (read in
    `JdbcStatements.held`, not run on a dead network).
  - What others do, read 2026-12-23: libpq, PostgreSQL's own client, turns keepalive on by default, with the system's
    times (https://www.postgresql.org/docs/17/libpq-connect.html). Go's keepalive asks after 15 seconds, then every 15, 9
    times, unless told otherwise (`net.KeepAliveConfig`). HikariCP asks for it on the driver, the database and the
    system, and suggests 60 seconds, then 3 times 5 apart, "after 70 seconds" by its count
    (https://github.com/brettwooldridge/HikariCP/wiki/Setting-Driver-or-OS-TCP-Keepalive).
  - What it costs: an idle connection in the pool sends one empty packet every 10 seconds, and is answered by one.
  - What it does not cover, and (m) still bounds:
    - A statement sent after the network died. The system sends its bytes again until it gives up, about 15 minutes on
      Linux, and asks for no sign of life meanwhile. Measured: still waiting at 100 seconds.
    - A server process that hangs while its machine lives, measured the same with PostgreSQL's stopped; and a proxy
      between, which answers for a server that is gone.
  - The others, named in `DriverTimeoutsTest` with why: Trino's driver asks again and again by request; MongoDB's sets
    its own, 2 minutes, then 9 times 10 seconds apart; Snowflake's asks by request too, once its timeout is set; H2's has
    no setting.
  - Tests: `ServerPoolPostgresTest` reads the three numbers off a socket PostgreSQL's driver opened, and loses one under
    a read; `SilentNetworkPostgresTest` has a request answered 500 for one; `DriverTimeoutsTest` reads them back from
    MariaDB's driver, which ignores a property it does not know, and holds every connector to a keepalive or a reason.
    No test drops packets: it takes root.
  - Every platform lite's CI runs on takes the three options: set and read back on Linux x86-64 and arm64, Windows Server
    2025 and macOS, on the build's JDK 25. A system that lacks them fails the open to PostgreSQL. Not run: a dead network
    from any but Linux x86-64.

## The one-seam goal

`ConnectionPool` is no hook: there is one implementation, the same for every door, edition and deployment.
`OneSeamLedgerTest` passes unchanged. `ConnectionPool.Shape` is an enum the pool branches on, by what a kind is (a
database, connections), never by who is asking, so it is no flag by the ruling's definition either.

## Not in this spike

- **MongoDB and the HTTP warehouses** stay as they are; each would declare its own `Kind`.
- **Measured shard times:** `//core:commons_connection_pool_test` is in `//gates:core`, placed by hand beside
  `//core:server_pool_postgres_test` in the four shard maps and listed as unmeasured; the next repack times it.

## Tests moved, changed or deleted (for the owner)

- **`KeeperTest` is deleted:** it tested `Keeper.Databases`, which is gone. Its cases are the pool's, in
  `CommonsConnectionPoolTest`: a key made once and two keys two databases; a failed make forgotten and a dead one made
  again; a make that fails is its maker's and the request that waited makes it in its turn; one make for a key while
  its requests wait and another key is not held up; a waiter stopped with its run; an idle one closed and made again,
  a lent one never; a spoiled one not lent again; past the most kept, the one unused longest closed
  (`pastTheMostKept_theOneUnusedLongestIsClosed`, restored with the cap, departure (f), on 2026-12-21). Two have no
  exact counterpart:
  - in `aSpoiledOneIsNotLentAgain_andClosesWithItsLastLoan`, a spoiled database staying open until its last loan:
    one borrower at a time leaves no second loan, and a spoiled one is closed as it is given back;
  - in `aWaiterIsStoppedWithItsRun_andTheMakeGoesOn`, the make going on after the waiter's stop: the pool's case stops
    a waiter while another holds the database, and does not check what the holder's make does after.
- **`KeptDatabaseIdleCloseTest`** runs on a pool of its own: the evictor closes an idle project database, where the
  keeper's sweep did; its answers are unchanged. It takes in the spike's `PooledKeptDatabaseTest` (deleted: the same
  cases), whose busy case it keeps.
- **`KeptDuckDbFilesTest`** (departure (g)): rewritten, on `main`'s cases, for one open file and a connection a request.
  - Its read-only assertions are now about what a request sends: a file is open read-write in every case (`main` opened
    it read-only for a read), and a request that reads is refused a change to it.
  - A read that waited for a write, and a read that came while a write waited, are now a second request that waits for
    nobody and sees the first's committed write. A waiting request stopped with its request or its run has no counterpart
    (nobody waits for a file); a write stopped between two tries is `DuckDbClashedWritesTest`'s.
  - New: one open file whatever the target's session statements; a file lite may not write opened read-only and read
    (run it as an ordinary user: root may write any file). Unchanged in substance: kept, and let go when released; a
    missing file refused and made by none; 200 overlapping requests each answered.
- **`RunStopTest.aRunWaitingForItsFileIsStoppedByItsDeadline` is deleted** (departure (g)): a run waited for its file
  while another held it, and no run waits for a file now. Its other cases, a run stopped while it runs, are unchanged.
- **`ConnectionLeaseTest.leaseReleasesOwnedKeepsBorrowed`** is `main`'s again (departure (g)): a file's session closes
  with its request.
- **New for departures (g) and (l):** `SharedDuckDbFilesTest` (requests on one file at once, each seeing what was
  committed; nothing on one's connection reaching the next; sixteen threads on two files as the evictor closes them),
  `DuckDbClashedWritesTest` (a clashed write run again and applied once, refused as it runs and at its commit; refused in
  DuckDB's words after its last try; another failure, and a caller's transaction, not run again; stopped between tries),
  and in the binding's `DuckRoundTripTest`, a read-only connection reading as any other and refused every change.
- **`BusyTest`** (departure (i)): checks the default is 30 seconds, where it checked a second, and runs its server with
  a wait of two seconds, its `Retry-After` still 1.
- **`CommonsConnectionPoolTest`, `KeptSessionTurnTest`, `WaitTest`** (departure (i)): each drops its assert that the
  busy refusal's retry time is the wait; the refusal carries none.
- **New in `ArchitectureTest`:** `theConnectionPoolAloneReachesItsLibrary`, the owner's condition above.
- **`DuckDbEngineBudgetTest`** reads the engine's memory from `DuckDbConnector`, unchanged.
- **New in `CommonsConnectionPoolTest`:** a kept database is lent again as it is, one a key; idle ones are closed on
  demand and a lent one is not. From the Fable review, 2026-12-21: a failed open's and a spoiled thing's place back
  among the key's idle places, empty (item 3; against the old give-back it finds none); two failed opens on a key
  nobody held, 2,000 times, each answered its own failure and never busy (20,000 timed out at the small test's minute
  on CI's runner); many requests past the most at once, the count back to the most at the next open (departure (f)),
  and since 2026-12-23 bounded while they run, with a close that takes longer than an open;
  a thread asking again for a database it holds refused at once, and lent it again once it is given back on another
  thread (departure (h)).
- **`CommonsConnectionPoolTest`'s busy and stop cases** (`aWaitForADatabaseEndsBusyOrStopped`,
  `aStopBeforeTheBorrowOrABoundPassingInTheWaitEndsIt`) hold the database on another thread, where they held it on
  the test's own: a thread asking again for one it holds is refused now (departure (h)). Their answers are unchanged.

## Evidence (the spike, 2026-12-20)

- **Contention** (2026-12-21, a benchmark in the session's scratch, never committed; macOS, 16 cores, JDK 25, other
  builds holding the load at 7 to 14, no-op things, a sleep for a query; each run 3 s after 1.5 s of warm-up; rerun
  2026-12-22 on a quiet machine, load 4 to 10, with the same findings but where noted):
  - At a rate near legend-engine's (100k requests a minute): 8 requests on a database's 8 connections, 5 ms queries
    (1,288 a second): a borrow 2 µs at the median, 40 µs at the 99th percentile (the library alone: 1 and 28 µs).
    256 requests over 64 databases, 100 ms queries (2,445 a second): 1.3 µs at the median; the tail, up to 90 ms, is
    keys drawn at random holding more than 8 requests, the same with the library alone, fair or not.
  - At saturation, the library's fair lock on each key's idle deque (`fairness` true) is the cost: 256 threads over
    64 keys, 1 ms holds, no key short of places, made 58,453 borrows a second (the library alone, fair, 58,926) at a
    median of 2.8 ms; unfair, 203,938, the ceiling of 256 threads with no pool. With no hold, one key: 35,000 to
    80,000 a second fair, 0.7 to 1.6 million unfair (quiet: 36,000 to 87,000 fair, 1.3 to 2 million unfair). The
    saturated 64-key case has two states: on the quiet machine one run made 96,762 a second at a median of 0.8 µs,
    the next 58,489 at 2.7 ms, the library alone, fair, the same (60,913 at 2.6 ms): a convoy on the fair lock forms
    or does not. Fairness keeps the tail when a key is oversubscribed: 32 requests
    on 8 connections, 5 ms queries, waited 18.7 ms at the median and 38 ms at the 99th percentile fair; unfair, under
    a microsecond at the median, but 349 ms at the 99th percentile and 1.1 s at worst. It stays on.
  - What `ConnectionPool` adds to the library: about 1 µs at the median, 12 µs at the 99th percentile.
  - Over the most (departure (f)): the table under the cap, above.
  - At 100 connections a key (departure (k); 2026-12-22, on the head that raised it, each case run at 8 and at 100
    back to back in one process, another session's benchmark holding the load at 9 to 16):
    - One key, 50 ms queries. 16 requests, `--max-queries`' default on this machine and so the most that hold a
      connection at once on a default server: 299 a second at 100 against 150 at 8, a borrow waiting 48 µs at the
      99th percentile against 55 ms. 100 requests: 1,870 a second (94% of the 2,000 that 100 connections serve)
      against 149, the 99th percentile 48 µs against 1.2 s. 256 requests: 1,842 a second against 149, a median wait
      of 90 ms (the 156 past 100 waiting their turn) against 1.7 s.
    - One key, 1 ms queries: 47,202 a second on 64 requests against 6,130. On 100 and 256 requests, 37,836 and
      20,089 a second, 38% and 20% of what 100 connections could serve: past 64 or so, the key's fair lock is the
      bound, not the 100. With no hold, 64 requests: 74,105 a second (the library alone, 74,204) against 17,348,
      the 99th percentile 319 µs against 12 ms. One key's fair lock serves about 40,000 to 75,000 borrows a second
      (2.4 to 4.5 million a minute); legend-engine's 100k requests a minute are about 1,700 a second.
    - 64 keys, 1 ms queries, 256 requests, six runs of each: 90,611 to 107,186 a second at 100 in five, 65,947 at a
      median of 2.4 ms in one (the convoy above), against 75,104 to 96,541 at 8.
    - Nowhere slower than 8 once repeated: the first run's one key, no hold, 8 requests (38,055 a second at 100
      against 56,869) measured about 84,000 for both in three runs more. Not measured: a connection's open and what
      the database spends on each one kept, which departure (k) states.

- **After the Fable review's fixes** (2026-12-21, run uncached, three tests at a time): `//core:core_tests_exec`,
  `core_tests_server`, `core_edge_tests`, `//core:commons_connection_pool_test` (15),
  `//core:server_pool_postgres_test` (14), `//core:guardrails`, `//core:census` and
  `//compatibility/test-runner:guardrails`: all passing. One revision before, whose only differences were the cap's
  sort (now a scan) and two catches since folded into one, `core_tests_integration` and every `//test-runner` suite
  passed too. The failed-open test, run once
  against the old give-back (the place dropped), failed with 20 of its 20,000 trials answered busy; with the fix, none.
  It runs 2,000 trials now, beside a test that reads the place back among the idle ones, which fails every time
  against the old give-back: 20,000 trials took the whole test past its minute on CI's runner.
  No guard pin moved: the cap finds the unused longest by a scan, not a sort, and the give-back's one broad catch is
  shared by the cap's close (`ErrorShapeGuardrailTest`'s note on `ConnectionPool.java`, still 3).

- **On the one pool, a kept file a kept database, in every suite run locally** (2026-12-20, three tests at a time:
  the machine was loaded by other builds, and at full concurrency three suites ran out of time together, then passed
  alone): `//core:core_tests_exec` (282 tests), `core_tests_server` (143) and `core_edge_tests` (814, among them
  `ServerFolderDuckDbTest`, which starts the shipped jar on a folder of DuckDB files); and, one revision before, whose
  only difference was a missing file refused for a write too, `core_tests_integration` (1,998), `core_tests_planner`
  and every `//test-runner` suite: all passing. Answers changed only where listed above
  (`KeptDuckDbFilesTest`, `ConnectionLeaseTest`'s file arm, `BusyTest`'s default). The first commit of the spike, the
  keeper replaced with files a pool of one, passed every per-push lane of the pull request's CI (compatibility, the
  corpus and PCT among them): no self-wait (departure (h)).
- A probe of a file this process may not write (2026-12-20): opened read-write, DuckDB refused it ("Permission
  denied"); hence the read-only opening (departure (g)). In a folder it may not write, the file was read and an insert
  failed at its commit.
- `//core:commons_connection_pool_test`: 12 tests pass (15 since 2026-12-21, above).
  - On the in-process database its JDBC driver reads, as `SERVER_CONNECTIONS`: the keeper pool's three cases moved
    from `KeeperTest` (a pool per identity and per setup, a dead idle connection replaced, waiters in order with busy
    past the wait), a stop during a failing alive check (no open after it, no interrupt left), and a connection closed
    while another waits (the waiter opens its own, on its own thread).
  - On a source of no JDBC (`Handle`), as connections: reused, closed when not kept, a dead one closed and opened
    again by its borrower, an idle one closed by the evictor.
  - The same source as in-memory databases: made once on the first request's thread while a second request waits and
    is lent the same one, another key not held up; a failed make made again by the request that waited, on its own
    thread; spoiled and dead ones made again; an idle one closed by the evictor and a lent one never; busy in the
    keeper's words; a stop during the wait; a stop made before the borrow (refused at once) and a timer-less control's
    bound passing during the wait (ended at the bound with the run's stop for its deadline); idle ones closed on demand
    and a lent one not.
- `//core:server_pool_postgres_test`: 14 tests pass on embedded PostgreSQL.
  - The keeper pool's ten cases: setup once, transaction ended, program SQL closes, lite's query leaves nothing,
    prepared statements kept, a killed backend not lent, busy after the wait, lifetime, the evictor's idle close, a
    declared server pooled per setup.
  - Four more: a stop ends a waiting borrow; a stop during the open does not interrupt it; waiters are served in
    order; a close failing unchecked on give-back fails nothing and frees its count.
- `//base`: `RunControl.untilBound()` is a new accessor, read by the pool's wait (departure (c)).
- The server (`//core:server`) and every target of `//core` build, and `MODULE.bazel.lock` is unchanged
  (`--lockfile_mode=error`).
- The other programs that reach exec build: `//datacube:app_postgres`, `//query:legend_server`,
  `//engine-client:lite_facts` and `//compatibility/...`.
- The guards pass: `//core:guardrails`, `//core:census`, `//core:core_tests_architecture`,
  `//compatibility/test-runner:guardrails`, `//tools/guards:all` and `//tools/deps:all` (32 targets), `//tools/ci:all`
  and `//parser-equivalence:update_ratchets_test`. The rows
  they needed, each with a dated note naming the spike:
  - exec's jar: its layer line, the core closure's one jar, the jar table's users (`//core:exec`, and
    `//core:core_next`, the generators' copy of core's sources);
  - `ConnectionPool`'s three broad catches (the library's `borrowObject` and `invalidateObject` declare `Exception`, and
    a kind's close on give-back), its four time comparisons and one floor in the carriage scan (time, never a cell), its
    wait row, and its one static (`PROCESS`);
  - out of their registers, with the keeper: `Keeper.FILES`, `SWEEPING`, `KINDS`, `LIMITS`, its sweep's wait row, its
    three counted fields, its funnel row; `PlanSessions.NAMED`, `SHARED` and `PROJECTS` (constants now); the spill
    counter's row names `DuckDbConnector`. `ConnectionPool` has no JDBC row: it holds no JDBC.
- **Not run locally:** `run-heavy`, the other platforms, MySQL and MariaDB, the cloud lanes, compatibility's suites
  and the corpus (the pull request's CI runs every per-push lane).
- **Requests sharing one open file** (departures (g) and (l)), measured 2026-12-23 on Linux, 4 cores, DuckDB 2.0.1,
  through the shipped server over HTTP, by benchmarks in the session's scratch, never committed: at most 8 requests
  running a query at once (`--max-queries`), 32 for the long read and the clashing clients. "Lent in turn" is this
  page's one session a file until then (`798b7c36`):

  | On one file | `main` | lent in turn | shared |
  |---|---|---|---|
  | one read, nothing beside it (median) | 72 ms | 68 ms | 65 ms |
  | 8 clients reading | 42 a second | 22 | 45 |
  | the same beside a write every 100 ms: reads, the write's median | 44, 85 ms | 24, 356 ms | 44, 73 ms |
  | 4 clients writing rows (the median of six alternating runs) | 254 a second | 212 | 255 |
  | 4 clients updating one row: refused | 536 of 1,002 | 0 of 744 | 2 of 599 |
  | small reads during one read of 2.6 to 2.9 s (median) | 30 ms | 1,333 ms | 26 ms |
  | the same, a write arriving too: the write, the small reads | 2,404 ms, 1,401 ms | 2,283 ms, 1,293 ms | 45 ms, 25 ms |

  - Clients updating one row as fast as they can, refused of all: 2 clients, `main` 33 of 189, lent in turn none, shared
    none of 303; 4 clients, 209 of 371, none, 1 of 486; 8 clients, 373 of 456, none, 6 of 644; 16 clients, 475 of 513,
    none, 20 of 650. In each, every accepted update was in the file, once.
  - A small read costs DuckDB about 1.0 ms alone and 1.5 ms in a read-only transaction of its own (from Python).
- **Throughput on one file under concurrent requests**, one session a file lent in turn, measured 2026-12-22 on macOS
  through `Sessions.open`, eight threads reading one file, a read of about 7.6 ms: 144 reads a second here, 993 on
  `main`. With a write every 100 ms beside them: 145 here, 995 on `main`; the write took 58 ms here and 0.8 ms on `main`
  (medians).
