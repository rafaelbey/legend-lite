// WHO THE PERSON AT THIS PAGE IS TO SNOWFLAKE (docs/designs/2026-12-26-query-from-anywhere.md): a token of theirs for each
// account, given by the company's own service where the page's settings name one (config.json `signIn`), else pasted by the
// person. It is in this tab's memory and nowhere else, so a reload asks again.

import type { SnowflakePerson, SnowflakeToken } from '../../engine-client/src/doors/snowflake.ts';
import { NotSignedIn } from '../../engine-client/src/warehouse-session.ts';

/** The person at this page, their tokens asked for once an account and again where Snowflake refuses one: every query that
 *  waits takes the one answer, and where that is none, a page is told how to ask again. */
export function snowflakePerson(service: string | undefined, ask: (account: string, why?: string) => Promise<SnowflakeToken> = pasted): SnowflakePerson {
  const held = new Map<string, { readonly given: Promise<SnowflakeToken>; token?: string }>();
  const person: SnowflakePerson = {
    signIn: ({ account, refused }) => {
      const has = held.get(account);
      if (has !== undefined && (refused === undefined || has.token !== refused.token)) return has.given;
      const now: { readonly given: Promise<SnowflakeToken>; token?: string } = {
        given: (service === undefined ? ask(account, refused?.why) : served(service, account)).catch((e: unknown) => {
          throw new NotSignedIn(e instanceof Error ? e.message : String(e), 'Snowflake', () => person.signIn({ account }), e);
        }),
      };
      held.set(account, now);
      now.given.then(({ token }) => { now.token = token; }, () => { if (held.get(account) === now) held.delete(account); });
      return now.given;
    },
  };
  return person;
}

/** The token that the company's `service` gives for the person whose browser asks, as OAuth writes one (`access_token`). */
async function served(service: string, account: string): Promise<SnowflakeToken> {
  const at = new URL(service, document.baseURI);
  at.searchParams.set('account', account);
  const not = (why: string): Error => new Error(`You are not signed in to Snowflake: ${at.origin}, which gives this page your token (config.json signIn), ${why}`);
  let answer: Response;
  try {
    answer = await fetch(at, { credentials: 'include', headers: { Accept: 'application/json' } });
  } catch {
    throw not('could not be reached from it');
  }
  if (!answer.ok) throw not(`answered ${answer.status}`);
  const { access_token: token } = await answer.json().catch(() => ({})) as { readonly access_token?: unknown };
  if (typeof token !== 'string' || token === '') throw not('answered no access_token');
  return { token, kind: 'OAUTH' };
}

/** A token of the person's own, pasted; `why`, in Snowflake's words, it takes the last one no more. */
function pasted(account: string, why?: string): Promise<SnowflakeToken> {
  const doc = document;
  const put = <K extends keyof HTMLElementTagNameMap>(tag: K, cls: string, parent: Element, text = ''): HTMLElementTagNameMap[K] => {
    const e = doc.createElement(tag);
    e.className = cls;
    e.textContent = text;
    parent.append(e);
    return e;
  };
  return new Promise((given, not) => {
    // it is on top of every other window, some of which close by Escape as soon as they hear of it
    const itsOwn = (e: KeyboardEvent): void => { if (e.key === 'Escape') e.stopPropagation(); };
    window.addEventListener('keydown', itsOwn, true);
    const dialog = put('dialog', 'dc-picker dc-app-floating', doc.body);
    dialog.style.cssText = 'width: fit-content; height: fit-content; padding: 16px 20px';
    dialog.setAttribute('aria-label', 'Sign in to Snowflake');
    const form = put('form', 'dc-picker-form', dialog);
    put('h2', 'dc-picker-title', form, 'Sign in to Snowflake');
    put('p', 'dc-picker-lead', form, `Paste a programmatic access token of yours for ${account}. You make one on Snowflake's own site, in your settings under Authentication.`);
    if (why !== undefined) put('p', 'dc-picker-note dc-bad', form, `Snowflake did not take the last one: ${why}`);
    const field = put('label', 'dc-picker-field', form);
    put('span', 'dc-picker-field-label', field, 'Token');
    const token = put('input', 'dc-picker-input', field);
    token.type = 'password';
    token.autocomplete = 'off';
    token.required = true;
    put('p', 'dc-picker-fine', form, 'It stays in this tab, and a reload asks again.');
    const actions = put('div', 'dc-picker-actions', form);
    put('button', 'dc-picker-button dc-primary', actions, 'Sign in').type = 'submit';
    const later = put('button', 'dc-picker-button dc-quiet', actions, 'Not now');
    later.type = 'button';
    later.addEventListener('click', () => dialog.close());
    form.addEventListener('submit', (e) => {
      e.preventDefault();
      given({ token: token.value.trim(), kind: 'PROGRAMMATIC_ACCESS_TOKEN' });
      dialog.close();
    });
    // Escape closes it too; a token given by then stays given
    dialog.addEventListener('close', () => {
      window.removeEventListener('keydown', itsOwn, true);
      dialog.remove();
      not(new Error('You are not signed in to Snowflake.'));
    });
    dialog.showModal();
  });
}
