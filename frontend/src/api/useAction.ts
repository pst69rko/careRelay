import { useRef } from 'react';
import { useMutation, useQueryClient, type QueryKey } from '@tanstack/react-query';
import { api, newIdempotencyKey } from './client';

export interface ActionRequest {
  path: string;
  method?: 'POST' | 'PUT' | 'PATCH' | 'DELETE';
  json?: unknown;
  headers?: Record<string, string>;
}

/**
 * A write with an Idempotency-Key per user intent (spec 15.3). The key is created on the first attempt and kept
 * while the same intent is retried (for example after a network error), so the server replays the stored
 * answer instead of doing the work twice. A successful call starts a new intent.
 */
export function useAction<T = unknown>(opts: { invalidate?: QueryKey[]; onSuccess?: (data: T) => void } = {}) {
  const qc = useQueryClient();
  const intent = useRef<{ fingerprint: string; key: string } | null>(null);
  return useMutation<T, Error, ActionRequest>({
    mutationFn: (req) => {
      const fingerprint = `${req.method ?? 'POST'} ${req.path} ${JSON.stringify(req.json ?? null)}`;
      if (!intent.current || intent.current.fingerprint !== fingerprint) {
        intent.current = { fingerprint, key: newIdempotencyKey() };
      }
      return api<T>(req.path, {
        method: req.method ?? 'POST',
        json: req.json,
        headers: { ...req.headers, 'Idempotency-Key': intent.current.key },
      });
    },
    onSuccess: (data) => {
      intent.current = null;
      for (const key of opts.invalidate ?? []) qc.invalidateQueries({ queryKey: key });
      opts.onSuccess?.(data);
    },
  });
}
