# Spike: materialized views on Deephaven, made by the loader (2026-12-20)

A record for step 4 of phase 6 (`docs/designs/2026-12-22-lakehouse-end-to-end.md`). Written from Deephaven's public
documentation, the `.proto` definitions lite's code was written from, and experiments on the pinned server; no
Deephaven source code was read. The spike's scripts were scratch and are not kept: that step builds the
loader's stage from this record.

## The question

Can the loader (the Groovy application script a Deephaven server runs at every start) take a `BatchTableRequest`'s
bytes, exactly as lite's planner wrote them, run them, and publish the result under a name in the server's global
scope, so that (a) every other session reads it by name, (b) it keeps ticking as its inputs tick, (c) it outlives the
session that made it, and (d) a restart makes it again?

**Answer: yes, with one change to how the loader does it.** The loader cannot make the view while it runs, because the
server is not listening yet. It works when the loader starts a background thread that sends the bytes to its own server
once the server is up. All four of (a) to (d) held, with no deadlock, no hang and no new warnings.

## Setup

Nothing in the repo was changed.

- **Application** (`app/legend.app`, written in the format `install.ts` writes):
  - `file_0=seed.groovy` stands in for the loader's tables: a ticking `trades` table, a row every 200 ms, bound the way
    the loader binds its tables.
  - `file_1=views.groovy` is the views stage. For each `<name>.hex` in the application directory, it:
    1. reads the hex as `BatchTableRequest` bytes (`BatchTableRequest.parseFrom(bytes)`, unchanged);
    2. signs in to its own server on 127.0.0.1 with the pre-shared key, using the `authorization:
       io.deephaven.authentication.psk.PskAuthenticationHandler <psk>` header and then the Bearer header the server
       sends back;
    3. sends the batch on `TableService.Batch`;
    4. binds the batch's exported result to `<name>` with `ConsoleService.StartConsole` and then
       `ConsoleService.BindTableToVariable`;
    5. releases the export and closes the session (`SessionService.Release`, then `SessionService.CloseSession`).

    It uses only the gRPC stubs generated from the protos and grpc-netty, both already on the server's classpath.
- **The two requests:**
  - `app/emea_x.hex` was built by hand from the protos' builders (`make_hand.groovy`): `s/trades`, then a where
    (`region == "EMEA"`), then an update (`x = qty * 2`), with the result exported as `e/7`.
  - `app/desk_stats.hex` was written by lite's planner: line 12 of `core/src/test/resources/deephaven/wire-vectors.txt`,
    the groupBy-by-desk query (avg, count distinct, max, min, count, then a sort). These are the bytes lite's target
    wrote in the parity run, which `DeephavenWireTest` holds equal to lite's own encoder. Its result is also `e/7`. It
    was not freshly planned today.
- **Client** (`client.groovy`, run with the server's `lib/*` on a separate JVM): a separate session written from the
  protos.
  - `probe` reads `s/<name>` with `FetchTable`. The size and the static flag come from
    `ExportedTableCreationResponse`. It then prints the table's first rows through a console command into the server
    log.
  - `make` is E3.
- **Run:** a script started the server, probed, ran E3, restarted the server, probed again and stopped, under a
  timeout: once in plaintext and once with TLS (a self-signed certificate for localhost and 127.0.0.1). No server was
  left running. The server logs of each run (the synchronous one, the thread in plaintext, the thread with TLS) were
  read for the counts below; like the scripts, they are not kept.

## E1: loopback from the loader

**E1a, synchronous (the views stage sends its requests inline, as the loader runs). Does not work.**
- An application script runs on the server's `main` thread before Jetty listens. The loopback call was refused 0.2 s
  after the stage began: `UNAVAILABLE: Connection refused`.
- The exception failed the application, and the server shut down. It did not hang or deadlock; it never starts.

**E1b, a background thread (the stage starts a thread and returns; the thread retries only while the server is
unavailable, then does the work). Works.**

Timing:
- The stage returned in 15 ms, and the server started as usual (in about 7 s, the same as with no views).
- Views were bound 1.4 s after "Server started on port" (plaintext) and 2.4 s after it (TLS).
- First run: the thread finished in 1.6 s with no retries needed; one session for each view.
- In every server log: 0 ERROR lines, and no WARN lines except the server's usual ones (the PSK banner and
  `/proc/net/ipv6_route`).

What held:
- **(a) Read by name.** A new session read `s/emea_x` and `s/desk_stats` with `success=true` and `static=false`.
  - The variable also showed up in the loader's own binding (`inScriptBinding=true`): the application's binding is the
    global scope.
- **(b) Ticking.**
  - `emea_x` grew from 22 rows to 35 rows in 5.3 s (plaintext), and from 31 to 45 in 5.6 s (TLS). That is the expected
    2.5 EMEA rows a second.
  - `desk_stats` values moved: D0's count went from 15 to 24 between two reads 5.3 s apart, with its average moving
    with it.
  - Both were already ticking at the first read, about 5 s after binding.
- **(c) Outlives the session.** The loader's session was released and explicitly closed before any read, and the views
  went on ticking (the reads above all came after the close).
- **(d) Restart.** After a stop and start, the loader made both views again: same sizes at bind time, ticking, and
  readable by name.

Things found along the way:
1. **A gap at start-up.** For about 1.5 to 2.5 s after the "Server started" line, the names do not exist yet; a read in
   that window gets `NOT_FOUND`. An install check or a client that waits for "Server started" must wait for the names
   instead.
2. **An uncaught exception in the loader's thread shuts the whole server down**, after it has started ("Initiating
   shutdown due to: Uncaught exception in thread legend-views"; seen when a typo in the script threw). A view that fails
   would take the server down unless the thread catches the error.
3. **One session for each view, or filled-in export ids.** Two batches that both export `e/7` in one session: the
   second failed with an opaque `INVALID_ARGUMENT` ("performance query recorder can only be set once"). One session per
   view fixes it, or so would filling in the id the way lite's placeholder places already do.
4. **The loader needs a credential and the transport trust.**
   - Credential: here the PSK, read from the server's own `-Dauthentication.psk`. A server with other authentication
     would need some credential the loader can read.
   - Trust: under TLS it trusted the server's own `cert.pem`, and that worked first time.

## E2: in process, without a network call

Public documentation only. I found no documented way for a server-side script to run a `BatchTableRequest`, its bytes,
or the equivalent operations without gRPC.
- The docs describe the Table service's batch only as a remote gRPC call.
- The nearest documented server-side extension is a custom `TicketResolver`, which resolves tickets to objects and does
  not run batches.
- `Sql.dryRun` gives a `TableSpec`, but no documented server-side way to run a `TableSpec` turned up, and lite's bytes
  are not a `TableSpec` anyway.

Following the brief, I stopped there.

Sources: https://deephaven.io/core/groovy/docs/conceptual/deephaven-core-api/ ,
https://docs.deephaven.io/core/release/v0.40.9/client-api/protobuf/ ,
https://deephaven.io/core/groovy/docs/how-to-guides/application-mode-script/

## E3: made by a client

lite has no Java Deephaven session of its own today: `DeephavenRequests` and `ProtoWire` write bytes but send nothing,
and lite's only sessions are the browser ones in `datacube/`. So E3 used a client written from the protos (`client.groovy
make`), which sends the same `desk_stats` bytes, binds the result as `e3_desk_stats` through the console service, and
closes its session.
- (a) Another session read `s/e3_desk_stats`.
- (b) It ticked: D0's count went from 35 to 44 between reads 5.3 s apart.
- (c) It outlived the closed session that made it.
- (d) After a restart it was gone (`NOT_FOUND`), in both runs. The server keeps nothing across a restart, so making it
  again needs something outside the server: a client that notices every restart (or polls) and sends the request again.
  Until then the name is missing, and if that client is down, the view stays missing.

## Recommendation

**Make materialized views in the loader (E1b).**
- Make one with a loopback call from a background thread the loader starts:
  - it sends each view's planner-written `BatchTableRequest` bytes, as they are, to its own server over gRPC, in its
    own session, signed in with the server's credential;
  - it binds the result to the view's name with `ConsoleService.BindTableToVariable`;
  - it releases its export and closes its session.
- In both runs (plaintext and TLS) this met all four requirements: (a) other sessions read it by name, (b) it ticks
  with its inputs, (c) it survives the closing of the session that made it, and (d) every start remakes it, with no
  deadlock or hang.
- Doing it inline in the loader is impossible: the server is not listening while the application runs, and the refused
  call fails the start.
- The design has to cover four things:
  - the 1.5 to 2.5 s window after "Server started" before the names exist (an install check must wait for the names,
    not that log line);
  - failure handling, since an uncaught error in the thread kills the server: decide whether a failed view should
    stop the server or be logged and skipped;
  - one session per view, or filled export ids;
  - where the loader gets its credential (here the PSK system property) and TLS trust.
- E2 has no documented route. E3 works for (a) to (c) but cannot give (d) without an outside process re-sending after
  every restart, so it is the weaker choice.
