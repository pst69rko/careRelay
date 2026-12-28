import { useSyncExternalStore } from 'react';

/** One short confirmation at the bottom of the screen. A tiny store, so any screen can say something. */
let current: { id: number; text: string } | null = null;
let timer: ReturnType<typeof setTimeout> | undefined;
const listeners = new Set<() => void>();

function set(next: typeof current) {
  current = next;
  listeners.forEach((l) => l());
}

export function say(text: string) {
  clearTimeout(timer);
  set({ id: (current?.id ?? 0) + 1, text });
  timer = setTimeout(() => set(null), 5000);
}

export function useToast() {
  return useSyncExternalStore((l) => { listeners.add(l); return () => listeners.delete(l); }, () => current);
}
