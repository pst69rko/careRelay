import type { BoardItem } from '../../api/types';
import { minuteOf, serverNow } from '../../time/ist';
import { LENGTHS } from '../../words';

const isFree = (it: BoardItem) => it.slotStatus === 'AVAILABLE' && !it.reservation && new Date(it.startAt) > serverNow();
const minutes = (it: BoardItem) => (Date.parse(it.endAt) - Date.parse(it.startAt)) / 60_000;

/** The visit lengths that fit from this time on: its own, and longer ones while the next times are free too. */
export function lengthsFrom(items: BoardItem[], from: BoardItem): number[] {
  const all = [...items].sort((a, b) => a.startAt.localeCompare(b.startAt));
  const own = minutes(from);
  const sums = [own];
  let end = from.endAt;
  for (const it of all.slice(all.indexOf(from) + 1)) {
    if (Date.parse(it.startAt) !== Date.parse(end) || !isFree(it)) break;
    sums.push(sums.at(-1)! + minutes(it));
    end = it.endAt;
  }
  const fit = LENGTHS.filter((n) => sums.includes(n));
  return fit.length ? fit : [own];
}

/** The hours that are shown: hours in which nobody works (a lunch break) are closed up to a narrow gap. */
export interface TimeLine {
  /** Where a minute of the day lies, in percent. */
  at: (minute: number) => number;
  hours: { hour: number; edge: 'start' | 'end' | null }[];
  units: number;
}
const GAP = 12;

export function timeLine(items: Pick<BoardItem, 'startAt' | 'endAt'>[]): TimeLine {
  const busy = new Set<number>();
  for (const it of items) {
    for (let h = Math.floor(minuteOf(it.startAt) / 60); h < Math.ceil(minuteOf(it.endAt, true) / 60); h++) busy.add(h);
  }
  if (busy.size === 0) for (let h = 9; h < 17; h++) busy.add(h);
  const blocks: { from: number; to: number; offset: number }[] = [];
  for (const h of [...busy].sort((a, b) => a - b)) {
    const last = blocks.at(-1);
    if (last && last.to === h) last.to = h + 1;
    else blocks.push({ from: h, to: h + 1, offset: last ? last.offset + (last.to - last.from) * 60 + GAP : 0 });
  }
  const end = blocks.at(-1)!;
  const units = end.offset + (end.to - end.from) * 60;
  return {
    units,
    at: (minute) => {
      const block = blocks.findLast((b) => minute >= b.from * 60) ?? blocks[0];
      return ((block.offset + Math.min(minute, block.to * 60) - block.from * 60) / units) * 100;
    },
    hours: blocks.flatMap((b) => Array.from({ length: b.to - b.from + 1 }, (_, i) => ({ hour: b.from + i, edge: i === 0 ? 'start' as const : b.from + i === b.to ? 'end' as const : null }))),
  };
}
