import { useEffect } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { getAccessToken, refreshAccessToken } from '../api/client';

/** Which cached queries a change hint touches. Hints carry no data: the client always re-reads (spec 16.3). */
const TOPIC_QUERIES: Record<string, string[]> = {
  APPOINTMENT: ['visits', 'visit', 'board', 'roster', 'cases', 'record'],
  PATIENT: ['patients'],
  WHATSAPP_MESSAGE: ['chats', 'chat', 'visit'],
  BILL: ['bills'],
  RESERVATION: ['board', 'slots', 'hold'],
  SLOT: ['board', 'slots', 'daySlots', 'vacancies'],
  VACANCY: ['vacancies', 'board'],
  OFFER: ['offers', 'offer', 'tasks', 'board', 'inbox'],
  WAIT_ENTRY: ['waitlist'],
  CALL_TASK: ['tasks', 'board'],
  DISRUPTION_CASE: ['cases', 'board'],
  ABSENCE: ['absences', 'cases', 'board'],
  INBOX: ['inbox'],
  WALK_IN: ['walkins', 'board'],
};

/**
 * Live updates over Server-Sent Events, read with fetch so the bearer token can be sent. Each "change" event
 * invalidates the matching queries; after a disconnect every query is refreshed, because hints may have been
 * missed while offline. Reconnects with capped backoff.
 */
export function useLiveUpdates(enabled: boolean) {
  const qc = useQueryClient();
  useEffect(() => {
    if (!enabled || typeof fetch === 'undefined' || typeof TextDecoder === 'undefined') return;
    const abort = new AbortController();
    let attempt = 0;
    let stopped = false;

    const invalidate = (topic: string) => {
      const keys = TOPIC_QUERIES[topic] ?? [];
      keys.forEach((k) => qc.invalidateQueries({ queryKey: [k] }));
      qc.invalidateQueries({ queryKey: ['inbox'] });
    };

    const connect = async () => {
      while (!stopped) {
        try {
          const token = getAccessToken();
          const res = await fetch('/api/v1/events', {
            headers: { Accept: 'text/event-stream', ...(token ? { Authorization: `Bearer ${token}` } : {}) },
            signal: abort.signal,
          });
          if (res.status === 401) {
            if (!(await refreshAccessToken())) return;
            continue;
          }
          if (!res.ok || !res.body) throw new Error('stream ' + res.status);
          if (attempt > 0) qc.invalidateQueries(); // we may have missed hints while disconnected
          attempt = 0;
          const reader = res.body.getReader();
          const decoder = new TextDecoder();
          let buffer = '';
          for (;;) {
            const { value, done } = await reader.read();
            if (done) break;
            buffer += decoder.decode(value, { stream: true });
            let idx;
            while ((idx = buffer.indexOf('\n\n')) >= 0) {
              const block = buffer.slice(0, idx);
              buffer = buffer.slice(idx + 2);
              let event = 'message';
              let data = '';
              for (const line of block.split('\n')) {
                if (line.startsWith('event:')) event = line.slice(6).trim();
                else if (line.startsWith('data:')) data += line.slice(5).trim();
              }
              if (event === 'change') invalidate(data);
            }
          }
        } catch {
          if (abort.signal.aborted) return;
        }
        attempt++;
        await new Promise((r) => setTimeout(r, Math.min(30_000, 1000 * 2 ** Math.min(attempt, 5))));
      }
    };
    void connect();
    return () => {
      stopped = true;
      abort.abort();
    };
  }, [enabled, qc]);
}
