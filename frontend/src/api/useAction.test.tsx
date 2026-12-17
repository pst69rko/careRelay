import { describe, expect, it } from 'vitest';
import { act, renderHook, waitFor } from '@testing-library/react';
import { http, HttpResponse } from 'msw';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import type { ReactNode } from 'react';
import { useAction } from './useAction';
import { server } from '../test/server';

function wrapper({ children }: { children: ReactNode }) {
  return <QueryClientProvider client={new QueryClient()}>{children}</QueryClientProvider>;
}

describe('useAction', () => {
  it('reuses the Idempotency-Key when the same intent is retried, and starts a new one after success', async () => {
    const keys: string[] = [];
    let fail = true;
    server.use(http.post('/api/v1/holds', ({ request }) => {
      keys.push(request.headers.get('Idempotency-Key') ?? '');
      if (fail) return HttpResponse.json({ code: 'INTERNAL_ERROR', message: 'boom' }, { status: 500 });
      return HttpResponse.json({ holdId: 'h1' }, { status: 201 });
    }));
    const { result } = renderHook(() => useAction(), { wrapper });
    const req = { path: '/holds', json: { slotId: 's1' } };
    await act(async () => { await result.current.mutateAsync(req).catch(() => {}); });
    fail = false;
    await act(async () => { await result.current.mutateAsync(req); });
    await act(async () => { await result.current.mutateAsync(req); });
    await waitFor(() => expect(keys).toHaveLength(3));
    expect(keys[0]).toBe(keys[1]);
    expect(keys[2]).not.toBe(keys[1]);
  });
});
