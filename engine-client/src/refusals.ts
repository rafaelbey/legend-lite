// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

/** What a database refuses a statement with, as it begins the words it says so in. */
const REFUSALS: readonly (readonly [words: RegExp, code: string])[] = [
  [/^relation ".*" does not exist/, '42P01'], [/^function .* does not exist/, '42883'], [/^schema ".*" does not exist/, '3F000'],
  [/^column .* does not exist/, '42703'], [/^permission denied for /, '42501'],
  [/^SQL compilation error:\s+\w+ '.*' does not exist or not authorized/, '2003'],
  [/^SQL compilation error:\s+Unknown user-defined table function /, '2143'], [/ must specify the database to use /, '90105'],
  [/^SQL compilation error:.*\sinvalid identifier '/s, '904'],
];

/** What the database that said `words` refused a statement with, where whoever ran it there keeps those and not the code:
 *  DuckDB, for a Postgres attached to it, and Snowflake, for one of several statements. */
export const refusedWith = (words: string): string | undefined => REFUSALS.find(([said]) => said.test(words))?.[1];
