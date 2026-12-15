// The HTTP API, as the console uses it. Signing in leaves a session cookie that no script can read,
// this one included; the browser sends it by itself. A company's key is used directly only when an
// operator opens that company's console, and then it lives in this tab's session storage. See
// docs/api.md for the contract and ADR 0024 for the sessions.
import { problemMessage } from './format.js';

const STORE = 'radar.session';

/** Who the cookie says is signed in: { kind: 'company' | 'operator', email } or null. */
let account = null;

/** What the sign in page may offer, as the server says. */
export const offers = { signUp: false, operatorSetup: false };

function borrowedKey() {
  try {
    const saved = JSON.parse(sessionStorage.getItem(STORE));
    return saved?.kind === 'company' && typeof saved.token === 'string' ? saved : null;
  } catch {
    return null;
  }
}

/** A key opened in this tab wins over the account signed in, until it is closed. */
export function session() {
  return borrowedKey() ?? account;
}

/** Opens a company's console with its key, in this tab only. */
export function openWithKey(token) {
  sessionStorage.setItem(STORE, JSON.stringify({ kind: 'company', token: token.trim() }));
}

/** Asks the server who the cookie belongs to. Run once, before the first screen. */
export async function restore() {
  const status = await call('GET', '/auth/session');
  account = status.session;
  offers.signUp = status.signUp;
  offers.operatorSetup = status.operatorSetup;
}

async function enter(path, body) {
  account = await call('POST', path, body);
  sessionStorage.removeItem(STORE);
}

export const signIn = (credentials) => enter('/auth/login', credentials);
export const signUp = (company) => enter('/auth/sign-up', company);
export const createOperator = (operator) => enter('/auth/operator', operator);

/** Gives the company that holds this key a login, and signs in with it. */
export async function createCompanyLogin(key, credentials) {
  await call('PUT', '/company/login', credentials, key);
  await signIn(credentials);
}

/** Forgets who is signed in, without telling the server: it already said the session is over. */
function forget() {
  if (borrowedKey()) {
    sessionStorage.removeItem(STORE);
  } else {
    account = null;
  }
}

/** Closes the borrowed key if there is one, and otherwise ends the session on the server. */
export async function signOut() {
  if (!borrowedKey()) {
    await call('POST', '/auth/logout');
  }
  forget();
}

/** A refused or failed call, with a sentence for the user and the problem's stable code. */
export class ApiError extends Error {
  constructor(status, problem) {
    super(problemMessage(status, problem));
    this.status = status;
    this.code = problem?.code ?? null;
  }
}

/** Calls /api/v1 as whoever is signed in, or with the key given. */
export async function call(method, path, body, key) {
  const opening = path.startsWith('/auth/');
  const token = key ?? (opening ? null : borrowedKey()?.token);
  const headers = {
    Accept: 'application/json, application/problem+json',
    // Proves the request comes from this page: no other site can add it. See ApiKeyFilter.
    'X-Radar-Console': '1',
  };
  if (token) {
    headers.Authorization = `Bearer ${token}`;
  }
  if (body !== undefined) {
    headers['Content-Type'] = 'application/json';
  }
  let response;
  try {
    response = await fetch(`/api/v1${path}`, {
      method,
      headers,
      body: body === undefined ? undefined : JSON.stringify(body),
      cache: 'no-store',
      credentials: token ? 'omit' : 'same-origin',
    });
  } catch {
    throw new ApiError(0, null);
  }
  if (response.status === 204) {
    return null;
  }
  const text = await response.text();
  let parsed = null;
  try {
    parsed = text ? JSON.parse(text) : null;
  } catch {
    parsed = null;
  }
  if (!response.ok) {
    if (response.status === 401 && !opening && !key) {
      forget();
    }
    throw new ApiError(response.status, parsed);
  }
  return parsed;
}
