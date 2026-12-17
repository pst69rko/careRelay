/** Small fetch wrapper: JSON, session cookie, CSRF header on writes, and the server clock offset. */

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

export async function api<T>(path: string, init: RequestInit & { json?: unknown } = {}): Promise<T> {
  const method = (init.method ?? 'GET').toUpperCase();
  const headers = new Headers(init.headers);
  headers.set('Accept', 'application/json');
  if (init.json !== undefined) headers.set('Content-Type', 'application/json');
  if (method !== 'GET' && method !== 'HEAD') headers.set('X-XSRF-TOKEN', await ensureCsrf());

  const res = await fetch('/api/v1' + path, {
    ...init,
    method,
    headers,
    credentials: 'same-origin',
    body: init.json !== undefined ? JSON.stringify(init.json) : init.body,
  });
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
  return body as T;
}
