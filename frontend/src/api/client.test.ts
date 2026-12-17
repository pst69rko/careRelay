import { http, HttpResponse } from 'msw';
import { afterEach, describe, expect, it } from 'vitest';
import { server } from '../test/server';
import { api, setAccessToken } from './client';

describe('api client tokens', () => {
  afterEach(() => setAccessToken(null));

  it('sends the access token as a bearer header', async () => {
    let seen: string | null = null;
    server.use(http.get('/api/v1/me', ({ request }) => {
      seen = request.headers.get('Authorization');
      return HttpResponse.json({ ok: true });
    }));
    setAccessToken('t1');
    await api('/me');
    expect(seen).toBe('Bearer t1');
  });

  it('refreshes once on 401 and retries with the new token', async () => {
    const auth: (string | null)[] = [];
    let refreshes = 0;
    server.use(
      http.get('/api/v1/me', ({ request }) => {
        const h = request.headers.get('Authorization');
        auth.push(h);
        return h === 'Bearer fresh' ? HttpResponse.json({ ok: true }) : new HttpResponse(null, { status: 401 });
      }),
      http.post('/api/v1/session/refresh', () => {
        refreshes++;
        return HttpResponse.json({ accessToken: 'fresh', tokenType: 'Bearer', expiresIn: 900, me: {} });
      }),
    );
    setAccessToken('stale');
    await expect(Promise.all([api('/me'), api('/me')])).resolves.toHaveLength(2);
    expect(refreshes).toBe(1); // concurrent 401s share one refresh
    expect(auth.at(-1)).toBe('Bearer fresh');
  });

  it('gives up with 401 when the refresh is refused', async () => {
    server.use(
      http.get('/api/v1/me', () => HttpResponse.json({ code: 'UNAUTHENTICATED', message: 'Please sign in.' }, { status: 401 })),
      http.post('/api/v1/session/refresh', () => new HttpResponse(null, { status: 401 })),
    );
    await expect(api('/me')).rejects.toMatchObject({ status: 401 });
  });
});
