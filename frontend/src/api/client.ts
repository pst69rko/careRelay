/**
 * Small fetch wrapper: JSON, bearer access token, silent refresh, and the server clock offset.
 *
 * The access token (a JWT, 15 minutes) lives only in this module's memory, never in localStorage, so a
 * script injected into the page cannot steal it from storage. The refresh token is an HttpOnly cookie the
 * browser sends only to /api/v1/session/*; when a call comes back 401 we refresh once and retry.
 */

export interface FieldError {
  field: string;
  message: string;
}

export class ApiError extends Error {
  status: number;
  code: string;
  fieldErrors: FieldError[];
  details?: unknown;

  constructor(status: number, code: string, message: string, fieldErrors: FieldError[] = [], details?: unknown) {
    super(message);
    this.status = status;
    this.code = code;
    this.fieldErrors = fieldErrors;
    this.details = details;
  }
}

let serverOffsetMs = 0;

/** Milliseconds to add to Date.now() to get server time (spec 16.2: countdowns never trust the device clock). */
export function serverOffset(): number {
  return serverOffsetMs;
}

export function recordServerNow(serverNow: string | undefined, receivedAt = Date.now()): void {
  if (serverNow) serverOffsetMs = new Date(serverNow).getTime() - receivedAt;
}

function readCookie(name: string): string | undefined {
  return document.cookie
    .split('; ')
    .find((c) => c.startsWith(name + '='))
    ?.split('=')[1];
}

async function ensureCsrf(): Promise<string> {
  let token = readCookie('XSRF-TOKEN');
  if (!token) {
    await fetch('/api/v1/session/csrf', { credentials: 'same-origin' });
    token = readCookie('XSRF-TOKEN');
  }
  return token ? decodeURIComponent(token) : '';
}

let accessToken: string | null = null;
let refreshing: Promise<boolean> | null = null;

export interface TokenResponse<M> {
  accessToken: string;
  tokenType: 'Bearer';
  expiresIn: number;
  expiresAt: string;
  me: M;
}

export function setAccessToken(token: string | null): void {
  accessToken = token;
}

/** For the live-updates stream, which uses fetch directly (EventSource cannot send an Authorization header). */
export function getAccessToken(): string | null {
  return accessToken;
}

/** A fresh Idempotency-Key for one user intent (spec 15.3). Reuse it when retrying the same intent. */
export function newIdempotencyKey(): string {
  return globalThis.crypto?.randomUUID?.() ?? `k-${Date.now()}-${Math.random().toString(36).slice(2)}`;
}

/** Swaps the refresh cookie for a new access token. Concurrent callers share one request. */
export function refreshAccessToken(): Promise<boolean> {
  refreshing ??= (async () => {
    try {
      const res = await fetch('/api/v1/session/refresh', {
        method: 'POST',
        credentials: 'same-origin',
        headers: { Accept: 'application/json', 'X-XSRF-TOKEN': await ensureCsrf() },
      });
      if (!res.ok) {
        accessToken = null;
        return false;
      }
      const body = (await res.json()) as TokenResponse<{ serverNow?: string }>;
      accessToken = body.accessToken;
      recordServerNow(body.me?.serverNow);
      return true;
    } finally {
      refreshing = null;
    }
  })();
  return refreshing;
}

const COOKIE_ENDPOINTS = ['/session', '/session/refresh'];

/** The call itself: headers, and one retry after a silent refresh. */
async function send(path: string, init: RequestInit & { json?: unknown }): Promise<Response> {
  const method = (init.method ?? 'GET').toUpperCase();
  const cookieCall = COOKIE_ENDPOINTS.includes(path) && method === 'POST';

  const once = async () => {
    const headers = new Headers(init.headers);
    headers.set('Accept', 'application/json');
    if (init.json !== undefined) headers.set('Content-Type', 'application/json');
    if (cookieCall) headers.set('X-XSRF-TOKEN', await ensureCsrf());
    if (accessToken && !cookieCall) headers.set('Authorization', `Bearer ${accessToken}`);
    return fetch('/api/v1' + path, {
      ...init,
      method,
      headers,
      credentials: 'same-origin',
      body: init.json !== undefined ? JSON.stringify(init.json) : init.body,
    });
  };

  const res = await once();
  return res.status === 401 && !cookieCall && (await refreshAccessToken()) ? once() : res;
}

/** A file behind the sign-in: a plain link cannot carry the token, so it is fetched and handed over as a local address. */
export async function fetchFile(path: string): Promise<Blob> {
  const res = await send(path, {});
  if (!res.ok) throw new ApiError(res.status, 'ERROR', 'This file could not be opened.');
  return res.blob();
}

export async function api<T>(path: string, init: RequestInit & { json?: unknown } = {}): Promise<T> {
  const res = await send(path, init);
  if (res.status === 204) return undefined as T;
  const text = await res.text();
  const body = text ? JSON.parse(text) : undefined;
  if (!res.ok) {
    throw new ApiError(
      res.status,
      body?.code ?? 'ERROR',
      body?.message ?? 'Something went wrong.',
      body?.fieldErrors ?? [],
      body?.details,
    );
  }
  if (body && typeof body === 'object' && 'serverNow' in body) recordServerNow(body.serverNow);
  if (body && typeof body === 'object' && 'accessToken' in body) {
    accessToken = body.accessToken;
    recordServerNow(body.me?.serverNow);
  }
  return body as T;
}
