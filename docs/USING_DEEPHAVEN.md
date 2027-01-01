# Using your own Deephaven server with legend-lite

> **WARNING: DEEPHAVEN IS NOT APACHE 2.0.** Legend-lite is under Apache 2.0. The Deephaven server you run is under
> the Deephaven Community License. As lite reads that licence's section 4, a firm may run the server for its own use,
> but may not let a third party define the schemas of the server's input tables, which the licence says include source
> tables. When you deploy to your server, lite's loader makes tables on it from your Kafka topics and delivered files:
> source tables, each with the schema your deployment's model defines. **Deploy only models your own firm defines, or
> get a commercial licence from Deephaven first.** Lite checks none of this. Read the licence itself, which comes with
> the server: this page is lite's reading of it, not legal advice.
>
> The same warning is at the top of lite's loader (`core/src/main/deephaven/legend-loader.groovy`), is printed by
> every install, and is written in your server's log each time the loader makes tables (phase 4's design,
> `docs/designs/2026-12-18-deephaven-landing-phase-4.md`, its question 1: the user, 2026-12-19).

## What you bring, and what lite brings

- **You bring** a Deephaven server you run, signed in to with a pre-shared key, and a Deephaven licence that covers
  how you use it. Lite is tested on Deephaven 43.1.
- **Lite brings** no Deephaven code. Lite's build holds no Deephaven package: lite sends the server's requests with its
  own client (`docs/DEEPHAVEN_PLAN_2026_10_22.md` DH11). The page loads Deephaven's JS library, for live grids, from
  your own server (`/jsapi/dh-core.js`) when it runs, never from lite. A server that serves none is refused by name.

## What lite does on your server

- **Reads.** A query planned by lite runs on your server as a Deephaven request. Its rows come back to the page, and
  a grid's view is followed live while it is shown.
- **Loads.** Lite's loader makes a deployment's tables, from their Kafka topics or delivered files, and checks each
  one against the deployment's plan before it publishes it. A table that is not as declared fails the server's start,
  naming it. Lite loads only a deployment's own tables, never a query's rows.
- **Materialized views.** After its tables, the loader makes each materialized view the deployment's plan lists:
  the request lite's planner wrote for the view's function, sent by the loader to its own server once the server
  listens, the answer published under the view's name. The server keeps a view current as the tables it reads
  change, and every start makes the views again. The loader signs in to its own server with the server's
  pre-shared key (`authentication.psk`), over the server's own certificate where it serves one
  (`ssl.identity.certChainPath`): a server signed in to any other way, or with a key it makes up for itself at each
  start, makes no view, and its log says so. A view
  that fails as it is made is named in the server's log, with why, and passed by, with each view that reads it;
  the server and its other tables run on, and only a grid that reads a view the server does not have is refused, by the
  view's name. After the server says it has started the views are not there yet until the
  loader has made them, one after another: a second for a few simple ones, more for many or for heavy ones. A grid
  refused meanwhile, on a page left open over a restart too, asks again by itself once the server holds what it reads. A
  view's key is trusted there, and nothing refuses one that comes twice.
- **Data products.** After the views, the loader makes a table of each access point of the data products the
  deployment deploys, the same way: `trades::Desk.positions` is `trades__Desk__positions`, which any client of the
  server opens by that name, and which the server keeps current all the time, open or not. One that takes parameters is
  not made, since a table takes none, nor one whose target is another database (`LH(Snowflake, |...)`); the
  server's log names each that is not made, and why. Lite's own reads of an access point never use these tables.
- **Source tables.** Every table the loader makes from a topic or a file is a source table: the loader fills it from
  your topics and files, and your deployment's model defines its schema, which is what the warning above is about. The
  loader makes none of Deephaven's own input tables, the kind a client writes rows into
  (`docs/DEEPHAVEN_PLAN_2026_10_22.md` DH15).

## Installing a deployment

1. Plan the deployment for your server: the planner's `deephaven` request, op `plan`, answers the deployment's plan
   (from TypeScript, `planner.deephaven('plan', { model, deployment })`, read by the install's `planOf`;
   `datacube/demo/deephaven/market/on-deephaven.ts` plans and installs the market demo's desk this way). The plan is
   data, never code.
2. Install it: the install (`datacube/demo/deephaven/install.ts`) writes the plan (`plan.json`), lite's loader and
   the application file (`legend.app`) into one folder, and prints the licence's warning.
3. Start your server with that folder as its application folder (`-Ddeephaven.application.dir=<folder>`), its Groovy
   console (`-Ddeephaven.console.type=groovy`), and `LEGEND_DEEPHAVEN_PLAN` set to the plan's path in its
   environment. At start the loader makes the tables and writes the warning in the server's log; a moment after
   the server listens it makes the views, and says each in the log.
