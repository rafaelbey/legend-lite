# Lite's server runs each request in the database as the caller (2026-12-24)

**Signed off:** the user, 2026-12-25: "For Postgres let's try the kerberos stuff". This signs Postgres. The user,
2026-12-26, asked "Shall I [...] (3) merge Kerberos for Postgres and then build the Windows version and the tests-only
Snowflake exchange" beside four other questions: "Yes to everything except instead of 50% hard coded maybe a tag value or
something that let's users choose the threshold including empty?  What do you think" (the exception is another
question's). Beside the question they were told, of the kind this page builds first: "Windows 11 Enterprise blocks it by
default, so the Windows version comes next". The Windows version is constrained delegation, "The restricted kind" below,
and is built. Of the section on Snowflake only the exchange is signed, for tests alone, and is built.

## The problem

The user, 2026-12-24: "Server needs to do auth delegation as the original user", and "I mean we need currentUserId in
views and udtfs that how we do row level permissions no!". `currentUserId()` is the database's own answer, so a filter
on it is right only where the session is the caller's. Lite's server knows no caller, and refuses a connection that
needs a sign-in.

## The rulings it rests on

- The user, 2026-12-25: "Legend does kerberos delegation in real deploy"; "is there any real solution where the server
  does not hold some God mode secret or that's like the standard expert way?"; "there is apache kerby as an in memory
  kdc and built in to jdk native kerberos client - what do you think of going for it?"
- A plan is SQL and data and names no user (G4, G11). Exec makes every session and takes no callbacks. A request that
  cannot run as its caller is refused, never run as someone else (invariant 4).

## The approach

A model's Postgres connection says `auth: DelegatedKerberos;`, Legend's own spelling, which lite parses today.

```
java -jar server_deploy.jar --kerberos-keytab lite.keytab
curl --negotiate -u : --delegation always https://lite.example.com/api/lite/v1/query/run -d @positions.json
```

1. **The caller's ticket comes with the request,** the standard way (`Authorization: Negotiate`), handed on. The server
   checks it with its own key, opens the database session with the ticket handed on, runs, closes, and keeps nothing.
   Postgres itself decides who it is. The Java runtime's own Kerberos does all of it; no jar is added.
   The driver opens the session on the thread that holds the ticket, with its own sign-in off and its login timeout
   (which moves to a thread without the ticket, on Java 25) replaced by a bound of 10 seconds on each read of the
   sign-in.
2. **The server holds one secret, its own key,** which only checks tickets. Postgres refuses the server signing in with
   it as anyone else. It holds no database password.
3. **Refused by name, with nothing opened.** `401`: no ticket; one that is forged, ended or for another service, or that
   the server's key or clock is not right for, in Java's own words too; a server started with no key. `403`: a good
   ticket that was not handed on, saying what to set (a `401` would ask for the same ticket again, and Firefox hangs on
   it). Never run as the server or as `anonymous`. Any other connection behaves as today.
4. **The session is encrypted by Kerberos,** always, so nobody between the two reads the rows or takes it over, and no
   certificate is needed. It asks for Postgres 12 or later, whose `pg_hba.conf` takes such a session (a `host` or
   `hostgssenc` line; one that takes only TLS sessions refuses it).
5. **A model names the host and the database, and nothing else.** Each is one value: a database name cannot carry a
   setting of the driver's, such as another role. A model that names a wrong host gains nothing: a ticket is good only
   for the database it was made for, and there the caller has only their own rights. The model's `serverPrincipal`
   changes nothing, as in legend-engine, where it only tells pooled connections apart.
6. **Another site's page cannot use a caller's ticket.** A browser attaches one by itself to the sites its company
   names, but it also names the page that asks (`Origin`), and the server refuses a page it was not told of before it
   reads the ticket. A page it was told of, or one on the caller's own machine, is let through as today, but the server
   never tells the browser that such a page may read an answer got with a ticket. So a page that uses tickets is served
   from lite's own address, which the server is told of (`LEGEND_LITE_ALLOWED_ORIGINS`).
7. **`load`, `deploy`, `refresh`, `check` and `publish`** stay commands a person runs, signed in as they are today.
   (Amended 2026-12-26: a load, a refresh and a deploy are a call of the server's too, run in the database as its caller
   as a query is: `deployment/run`, `docs/designs/2026-12-25-load-and-refresh-from-anywhere.md`. The user, 2026-12-25, of
   the database's own grants deciding who may load through the server: "3- agreed". The commands themselves are as they
   were, and "What it will not do" is of them.)

**Who may use Kerberos in the code.** The user, 2026-12-25: "Need to make sure can't leak into compiler in any way".
Two classes name Java's Kerberos: `Caller`, a person's ticket, and the server's `KerberosKey`, which reads it.
`Caller` is a library of its own that only exec, `Execution` and the server depend on, by the build's pinned list. Two
tests hold it: `ArchitectureTest`, class by class, shown to fail on classes planted in the compiler, the planner and the
browser's API; and `KerberosClosureTest`, over every form the compiler ships in. Apache Kerby may be used by one library
of test support, `//testing:kerberos`, as may the tests' other login server, MIT's; neither is in anything that
ships.

**What this kind costs, and the kind it does not do.** The caller hands on a whole ticket: until the request ends, the
server could use it for anything that caller may do, so whoever took over the server could act as the people calling it
then, and as nobody else. The narrower kind, where a company's login server lets lite act for a caller only towards
services it names (constrained delegation), works another way: no ticket is handed on, and the server asks for one. It
is "The restricted kind" below. legend-engine takes both.
The server speaks plain HTTP, as today, and goes behind the company's TLS.

## A caller that does not come through lite's server

Nothing more is needed. A query, a view and a function each ask the database who the session acts as, so Python or Java
signed in to Postgres as themselves get their own rows. A browser page has no database connection of its own: it goes
through lite's server.

## Tried by hand, 2026-12-25

Kerby 2.1.2 in the test's process, the pinned driver, Postgres 16.15:

| What | What it answered |
|---|---|
| alice's request, then bob's, with a row policy on `current_user` | each their own rows, over a session Postgres reports as encrypted |
| No ticket; a made-up one | `401` |
| A ticket not handed on | the server had nothing to use |
| alice's request asking to be bob; the server alone with its key, as alice | refused by Postgres |
| All the server does for a request, not encrypted | 12 ms, 9 of it Postgres's sign-in (medians of 40; an earlier run, 9 to 11 ms) |

## The restricted kind, as Windows companies use it: constrained delegation

**Signed off:** the user, 2026-12-25: "Will we also fix windows?"; and 2026-12-26, asked to "build the Windows version"
(the whole question and answer are at the top): "Yes to everything except [...]", the exception another question's. The
downside as told to them: "Someone who took over lite's server could act as anyone who had used it, on those databases,
until that person's ticket ends".

**How it works.** This is the Windows version the user asked for, and what Kerberos calls constrained delegation. The
person signs in to lite with a ticket for lite alone and hands nothing on. lite signs in to the
company's login server as its own account, shows it that ticket, and asks for one to Postgres in the person's name. The
login server gives it only for the services on a list it keeps for lite's account. Postgres sees the person, as today:
views, functions and row policies need no change. A person who does hand their ticket on is served as today.

**What an administrator sets.**
- On the login server: lite's account may act for people towards `postgres/<the database's host>` (Windows calls it
  "trust this user for delegation to specified services only", "use Kerberos only").
- On lite's server: one more setting, `--kerberos-principal HTTP/lite.example.com@EXAMPLE.COM`, the name its key signs
  in by. Without it the server signs in nowhere and takes only tickets handed on, as today.

**What is refused, with nothing opened.** A database that is not on the list, a person the company has marked as never to
be acted for, and a ticket that is not forwardable (`kinit -f` asks for one that is): `403`, in the login server's own
words and naming all three, since it gives them one number. The driver says only that the connection could not be set up,
so the server asks for the ticket itself before the database is reached, for a ticket handed on too: about 1 ms of a
request's 20 (medians of 100, the two kinds within 1.1 ms of each other).

**What fails, and is not the person's to put right.** A login server that is down or knows no such database, and lite's
account no longer signed in: the run fails as a connection that could not be opened (`500`), in the login server's words.
One that takes the call and never answers holds a request that asks it for a ticket for 91 seconds (tried by hand,
2026-12-26): Java asks three times and waits 30 seconds each, unless the company's `krb5.conf` says less (`kdc_timeout`,
`max_retries`). Where lite's own account is signed out by then, someone who handed nothing on is told so at once.

**lite's account is kept signed in by a thread of its own,** so no request waits for that, and one that opens nothing as
its sender never asks the login server anything: again when half its ticket's life is over, and within a minute where
that failed, which the server's log says. A server that cannot sign in with its name and key does not start. A session is
opened with that one person's right and no other, so it can never open as lite's own account.

**The downside.** lite's account now can ask for something. Whoever took over the server could act as anyone who has
called it, towards the listed services only, for as long as that person's ticket lasts. Today they could act as a caller
towards everything, but only until that request ends. They could not act as someone who never called.

**Where it goes.** `KerberosKey` and `Caller` stay the only two classes that name Kerberos; the compiler, the planner
and the plan do not change, and no jar is added.

**Tried by hand, 2026-12-25,** with Java's own Kerberos, the pinned driver and Postgres 16.15; neither person handed a
ticket on:

| Tried | Got |
|---|---|
| alice, then bob, signs in | their own user and only their own rows, by a row policy; the session encrypted |
| alice asks to be bob, and bob alice | Postgres refuses both |
| Postgres taken off the list | refused, nothing opened |

**What the test proves, and what not.** `//core:kerberos_restricted_test`, on every pull request, through lite's
server: alice and bob, in turn and forty at once, each get only their own rows and hand nothing on; the session is never
lite's own account's; the same Postgres by a name that is not listed, a person marked as never to be acted for, and a
ticket that is not forwardable, are refused with nothing opened; a login server that is down, before and after the
account's ticket of 10 seconds has ended, is named as that and never as a refusal, and lite goes on by itself once it is
back; a ticket handed on is served as before; without the setting nothing is asked for. That one cannot ask to be the
other is Postgres's own answer, tried by hand above: lite's server only ever asks for the name on the ticket.

Its login server is MIT's, unmodified, its accounts in OpenLDAP: Debian 12's packages with every library they load but
the C library's own, each by checksum, 9,195,592 bytes, used by tests alone and in nothing that ships
(`tools/postgres/mit_kerberos.bzl`, with each one's licence: 24 of the 35 packages are permissive, MIT, BSD, OpenLDAP's
and Apache-2.0 among them, and 11 are LGPL libraries that MIT's or OpenLDAP's programs load). Kerby cannot do this kind,
and Heimdal 7.8 checks the person's ticket against the server's name. **It is not a real Windows login server:** that is
shown only by a trial at a company that has one. Such a trial may find that the account's name there is not
`HTTP/<its name>`.

## Snowflake: a ticket exchanged for a token, in tests alone

The user, 2026-12-25: "for snowflake I have another crazy idea - can we have a service that "exchanges" a users kerberos
ticket for an oauth token?  In that service for test we can use the current snow test credential we have?  Is that a bad
idea for testing?" **Signed off:** the user, 2026-12-26, asked about "the tests-only Snowflake exchange" (the whole question
and answer are at the top): "Yes to everything except [...]", the exception another question's. Its downside as told to
them: "It can't show two people seeing different rows".

**It is a good idea, and Legend's own shape.** In legend-engine (read at 4.145.0) an `IntermediationRule` turns one
credential a caller holds into another a database takes. The service holds the powerful secret, the key that signs tokens,
so neither the page nor lite's server does.

**What is built.** `SnowflakeExchange` (`//testing:snowflake_exchange`): a page asks it for a token; the browser sends the
person's Kerberos ticket by itself, and hands nothing on; the service checks the ticket with its own key and answers with a
token for Snowflake that lasts 10 minutes, signed with our test user's key. The page then runs a command on Snowflake by
the product's own door (`engine-client/src/doors/snowflake.ts`), planned by lite's server. The service answers one page: a
browser sends the ticket whichever page asks, so another site's is turned away before its ticket is read.

**It is in nothing that ships.** It is a library of test support that only `//core`'s tests may name, on this machine's own
address; `KerberosClosureTest` fails if the compiler or the shipped server reaches it. The product gains no code for it.

**What it shows,** each ticket that is good, a person with none and another site's page in a real Firefox, and the tickets
that are not good sent by a program:

| Test | Shows |
|---|---|
| `//core:snowflake_exchange_test`, on every pull request | alice's ticket, then bob's, gets their page a token, and a load runs with it on a stand-in for Snowflake that checks the token's user, key, times and signature; no token for no ticket, a made-up one, one for another service, one sent before, or another site's page |
| `//core:snowflake_exchange_live_test`, by hand and with the label `run-cloud` | alice's page lands a file of three rows on our Snowflake account, in a schema of the test's own, dropped after. Passed by hand, 2026-12-26 |

**What it cannot show.**
- **Two people seeing different rows.** Our account has one user, and every token is for that user, whoever asks.
- **lite's server signing in to Snowflake.** The page does, over Snowflake's HTTPS API. The pinned driver (4.4.0), given
  such a token as its OAuth one, answered "Invalid OAuth access token." (2026-12-25).
- **A company's own service.** Snowflake trusts ours because the token is signed by our user's key, not because it trusts
  a service.

**What real use needs:** one integration, made once by an account administrator, that makes Snowflake trust the
service's key, and a Snowflake user for each caller (its documents; not tried). Until then Snowflake through lite's server
waits for an administrator. (Amended 2026-12-26: or it runs with a token the person makes in Snowflake for themselves,
which each request carries: step 6 of `docs/designs/2026-12-26-query-from-anywhere.md`.)

## What it will not do

- Build anything for BigQuery or Databricks, or for Snowflake but the tests' exchange; show a sign-in page; serve TLS; decide who may read what.
- Keep signed-in sessions between requests.
- Sign a command in by Kerberos: `load`, `deploy` and `refresh` have no way in yet to a database that takes only that.
  The natural next step is to sign them in with the ticket the person already holds.
- Open such a connection from legend-engine's own route, which goes on refusing it by name.
- Change a plan, or what `currentUserId()` writes: the views' page says that.

## The proof

With every pull request, on Linux, Kerby and a real Postgres:

- one request as alice and as bob gives each their own rows, through `currentUserId()` in the query, a view, a function
  and a row policy of the database's own; the two plans are the same bytes;
- the two at the same time, many times over: neither ever gets the other's rows;
- every refusal of item 3, by name, with nothing opened; a database name and a host that carry a setting; another
  site's page; a request to DuckDB with no header runs as today;
- after each request no session is left, and no ticket is in a plan, a log line or an error;
- alice and bob, each signed in with `kinit`, get their own rows from a Python script (`requests` with
  `requests-gssapi`) and from a real browser (Firefox) on a page of lite's own address, which sends the ticket by
  itself; from both, a ticket not handed on is refused by name; in alice's browser, another site's page opens nothing,
  and a page of her own machine may not read what her ticket got.

The tests' Postgres is built without Kerberos, so this test has another, from conda-forge, by checksum: 28,840,363
bytes to download, in no shipped artifact. Its licences are permissive but for two small libraries it loads, which are
LGPL. Kerby (Apache-2.0) is the tests' alone too, and so are Firefox and its driver (MPL-2.0; 87,373,024 bytes) and the
Python packages (ISC and BSD; 620,711 bytes).

**Chrome,** 2026-12-25, by hand: headless Chromium signs in as alice and is told her ticket was not handed on. Chrome
hands one on only where a policy file in a system folder says so (`AuthNegotiateDelegateAllowlist`), which a test in
CI may not write, and the machine it was tried on forbids Kerberos in Chrome by a policy of its own. So Chrome handing
a ticket on is not shown.

## Tier and landing

Tier 2. One pull request naming this page, with a register row (which connections sign in as the caller, and how, beside
legend-engine's), and the phase's page and the views' page amended where they say the server is its own user.
