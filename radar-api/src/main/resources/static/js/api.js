// The HTTP API, as the console uses it. The token lives in this tab's session storage only: it is
// gone when the tab closes, and no other tab or site can read it. See docs/api.md for the contract.
import { problemMessage } from './format.js';

const STORE = 'radar.session';

/** { kind: 'company' | 'operator', token } or null. */
export function session() {
  try {
    const saved = JSON.parse(sessionStorage.getItem(STORE));
    return saved && typeof saved.token === 'string' ? saved : null;
  } catch {
    return null;
  }
}

export function signIn(kind, token) {
  sessionStorage.setItem(STORE, JSON.stringify({ kind, token: token.trim() }));
}

export function signOut() {
  sessionStorage.removeItem(STORE);
}

/** A refused or failed call, with a sentence for the user and the problem's stable code. */
export class ApiError extends Error {
  constructor(status, problem) {
    super(problemMessage(status, problem));
    this.status = status;
    this.code = problem?.code ?? null;
  }
}

/** Calls /api/v1 with the session's token. A 401 ends the session: the key is no longer good. */
export async function call(method, path, body) {
  const current = session();
  const headers = { Accept: 'application/json, application/problem+json' };
  if (current) {
    headers.Authorization = `Bearer ${current.token}`;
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
      credentials: 'omit',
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
    if (response.status === 401) {
      signOut();
    }
    throw new ApiError(response.status, parsed);
  }
  return parsed;
}
