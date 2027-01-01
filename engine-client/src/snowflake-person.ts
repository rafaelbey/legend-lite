// WHO A PAGE ASKS SNOWFLAKE AS (docs/designs/2026-12-26-query-from-anywhere.md): the place a company plugs its own sign-in in.

/** A token a person is signed in to Snowflake with, and its kind as Snowflake names it. */
export interface SnowflakeToken {
  readonly token: string;
  readonly kind: 'OAUTH' | 'KEYPAIR_JWT' | 'PROGRAMMATIC_ACCESS_TOKEN';
}

/** Whom a token is asked for: the account, by the address that it goes to and no other; and the token that this account has
 *  just refused, with its words, where another is asked for. */
export interface SignInAsked {
  readonly account: string;
  readonly refused?: { readonly token: string; readonly why: string };
}

/** A person's Snowflake: their token, asked for at each request, since one ends; and what sends the requests, the page's own
 *  `fetch` unless said. A token that is refused is asked for again, twice at most, and no more where the same one is given. */
export interface SnowflakePerson {
  signIn(asked: SignInAsked): Promise<SnowflakeToken>;
  readonly fetch?: typeof globalThis.fetch;
}
