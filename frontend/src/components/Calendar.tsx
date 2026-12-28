import { useEffect, useRef, useState, type KeyboardEvent } from 'react';
import { Box, Button, IconButton, Popover, Stack, Typography } from '@mui/material';
import { addDays, dateFieldLabel, dayLabel, shortDay, todayIst } from '../time/ist';
import { tokens } from '../theme';
import { display } from './ui';

const MONTHS = ['January', 'February', 'March', 'April', 'May', 'June', 'July', 'August', 'September', 'October', 'November', 'December'];
const pad = (n: number) => String(n).padStart(2, '0');

/** "2027-06" moved by n months. */
function shiftMonth(month: string, n: number): string {
  const i = Number(month.slice(0, 4)) * 12 + Number(month.slice(5)) - 1 + n;
  return `${Math.floor(i / 12)}-${pad((i % 12) + 1)}`;
}

/** The days of a month with the empty cells before Monday the 1st. */
export function monthCells(month: string): (string | null)[] {
  const [y, m] = [Number(month.slice(0, 4)), Number(month.slice(5))];
  const lead = (new Date(Date.UTC(y, m - 1, 1)).getUTCDay() + 6) % 7;
  const length = new Date(Date.UTC(y, m, 0)).getUTCDate();
  return [...Array<null>(lead).fill(null), ...Array.from({ length }, (_, i) => `${month}-${pad(i + 1)}`)];
}

export interface CalendarProps {
  value: string;
  /** Last day, for a range. */
  to?: string;
  range?: boolean;
  onPick: (from: string, to: string) => void;
  min?: string;
  max?: string;
  /** Free times per day. Days that are missing cannot be chosen. */
  free?: Map<string, number>;
  /** The shortcut at the bottom. "Today" unless given. */
  quick?: { label: string; from: string; to: string };
}

/**
 * A month at a time. Used open on the schedule pages and inside a pop-up everywhere else. Arrow keys move by day and
 * week, Page Up and Page Down by month.
 */
export function Calendar({ value, to = value, range, onPick, min, max, free, quick }: CalendarProps) {
  const today = todayIst();
  const [month, setMonth] = useState((range ? to : value || min || today).slice(0, 7));
  const [first, setFirst] = useState<string | null>(null);
  const [cursor, setCursor] = useState(value || today);
  const grid = useRef<HTMLDivElement>(null);
  const focusNext = useRef(false);
  const from = first ?? value;
  const until = first ?? to;

  useEffect(() => {
    if (value) { setMonth(value.slice(0, 7)); setCursor(value); }
  }, [value]);
  useEffect(() => {
    if (!focusNext.current) return;
    focusNext.current = false;
    grid.current?.querySelector<HTMLElement>(`[data-day="${cursor}"]`)?.focus();
  }, [cursor, month]);

  const closed = (d: string) => (!!min && d < min) || (!!max && d > max) || (!!free && !free.get(d));
  const cells = monthCells(month);
  const tabStop = cells.includes(cursor) ? cursor : cells.find((d) => d && !closed(d)) ?? cells.find(Boolean);

  function pick(d: string) {
    if (closed(d)) return;
    if (!range) return onPick(d, d);
    if (first && d >= first) { setFirst(null); return onPick(first, d); }
    setFirst(d);
  }
  function go(d: string) {
    focusNext.current = true;
    setCursor(d);
    setMonth(d.slice(0, 7));
  }
  function onKey(e: KeyboardEvent, d: string) {
    const step: Record<string, number> = { ArrowLeft: -1, ArrowRight: 1, ArrowUp: -7, ArrowDown: 7 };
    if (step[e.key]) go(addDays(d, step[e.key]));
    else if (e.key === 'PageUp' || e.key === 'PageDown') {
      const target = shiftMonth(month, e.key === 'PageUp' ? -1 : 1);
      const last = monthCells(target).at(-1)!;
      go(`${target}-${d.slice(8)}` > last ? last : `${target}-${d.slice(8)}`);
    } else return;
    e.preventDefault();
  }

  const shortcut = quick ?? (closed(today) ? null : { label: 'Today', from: today, to: today });
  return (
    <Box sx={{ p: { xs: 2, sm: 3.5 }, width: 378, maxWidth: '100%', boxSizing: 'border-box' }}>
      <Stack direction="row" sx={{ alignItems: 'center', height: 44, mb: 1.5 }}>
        <Arrow label="Previous month" d="M8 1L1.5 7.5 8 14" onClick={() => setMonth(shiftMonth(month, -1))} />
        <Typography component="span" aria-live="polite" sx={{ ...display, fontSize: 22, flex: 1, textAlign: 'center' }}>
          {MONTHS[Number(month.slice(5)) - 1]} {month.slice(0, 4)}
        </Typography>
        <Arrow label="Next month" d="M1 1l6.5 6.5L1 14" onClick={() => setMonth(shiftMonth(month, 1))} />
      </Stack>
      <Box ref={grid} role="group" aria-label="Choose a day" sx={{ display: 'grid', gridTemplateColumns: 'repeat(7, minmax(0, 1fr))' }}>
        {['Mo', 'Tu', 'We', 'Th', 'Fr', 'Sa', 'Su'].map((w) => (
          <Box key={w} component="span" aria-hidden="true" sx={{ fontSize: 14, color: tokens.ink2, textAlign: 'center', pb: 1 }}>{w}</Box>
        ))}
        {cells.map((d, i) => {
          if (!d) return <span key={i} />;
          const off = closed(d);
          const on = d === from || (range && d === until);
          const inside = range && d > from && d < until;
          const edge = range && from !== until && on;
          const n = free?.get(d) ?? 0;
          return (
            <Box key={d} component="button" type="button" data-day={d} tabIndex={d === tabStop ? 0 : -1} onClick={() => pick(d)}
              onKeyDown={(e: KeyboardEvent) => onKey(e, d)} aria-pressed={!!on} aria-disabled={off || undefined}
              aria-current={d === today ? 'date' : undefined}
              aria-label={dayLabel(d) + (free ? (n ? `, ${n} free ${n === 1 ? 'time' : 'times'}` : ', no free times') : '')}
              sx={{ font: 'inherit', height: 50, border: 0, p: 0, cursor: off ? 'default' : 'pointer', color: on ? '#fff' : off ? '#66776F' : tokens.ink,
                background: inside ? tokens.celadon2 : edge
                  ? `linear-gradient(90deg, ${d === from ? 'transparent 50%' : tokens.celadon2 + ' 50%'}, ${d === from ? tokens.celadon2 + ' 50%' : 'transparent 50%'})` : 'none',
                borderRadius: inside && i % 7 === 0 ? '23px 0 0 23px' : inside && i % 7 === 6 ? '0 23px 23px 0' : 0,
                '&:focus-visible': { outline: 'none', '& > span': { outline: `2px solid ${tokens.rose}`, outlineOffset: 1 } },
                '&:hover > span': off || on ? {} : { bgcolor: tokens.celadon } }}>
              <Box component="span" sx={{ width: 46, maxWidth: '100%', height: 46, mx: 'auto', borderRadius: '50%', display: 'flex', flexDirection: 'column',
                alignItems: 'center', justifyContent: 'center', gap: '3px', bgcolor: on ? tokens.pine : 'transparent',
                boxShadow: d === today && !on ? `inset 0 0 0 1px ${tokens.pine}` : 'none' }}>
                {Number(d.slice(8))}
                {free && <Box component="span" sx={{ height: 3, borderRadius: 2, bgcolor: 'currentColor', opacity: 0.75, width: n > 8 ? 20 : n > 4 ? 12 : n ? 4 : 0 }} />}
              </Box>
            </Box>
          );
        })}
      </Box>
      <Stack direction="row" sx={{ alignItems: 'center', justifyContent: 'space-between', gap: 2, mt: 2, pt: 1, borderTop: `1px solid ${tokens.line}` }}>
        <Typography variant="body2" color="textSecondary">
          {range ? (first ? 'Now choose the last day' : 'Choose the first day, then the last') : free ? 'A longer line means more free times' : 'Choose a day'}
        </Typography>
        {shortcut && <Button variant="text" sx={{ flex: 'none' }} onClick={() => { setFirst(null); setMonth(shortcut.to.slice(0, 7)); onPick(shortcut.from, shortcut.to); }}>{shortcut.label}</Button>}
      </Stack>
    </Box>
  );
}

function Arrow({ label, d, onClick }: { label: string; d: string; onClick: () => void }) {
  return (
    <IconButton aria-label={label} onClick={onClick}>
      <svg width="9" height="15" viewBox="0 0 9 15" fill="none" stroke="currentColor" strokeWidth="1.4" aria-hidden="true"><path d={d} /></svg>
    </IconButton>
  );
}

/** Every date in the app is chosen here: a quiet field that opens the calendar. */
export function DateField({ label, bare, placeholder = 'Choose a day', onPick, ...calendar }: CalendarProps & {
  label: string; bare?: boolean; placeholder?: string;
}) {
  const [anchor, setAnchor] = useState<HTMLElement | null>(null);
  const { value, to = value, range } = calendar;
  const shown = !value ? placeholder : range && to !== value ? `${shortDay(value)} to ${shortDay(to)}` : dateFieldLabel(value);
  return (
    <>
      <Box component="button" type="button" aria-haspopup="dialog" aria-expanded={!!anchor} onClick={(e: React.MouseEvent<HTMLElement>) => setAnchor(e.currentTarget)}
        sx={{ font: 'inherit', width: '100%', textAlign: 'left', background: 'none', border: 0, borderBottom: bare ? 0 : `1px solid ${tokens.rule}`, p: 0,
          minHeight: 56, cursor: 'pointer', color: tokens.ink, display: 'flex', alignItems: 'flex-end', gap: 2,
          '&:hover': { borderBottomColor: tokens.ink }, '&:focus-visible': { outline: `2px solid ${tokens.rose}`, outlineOffset: 3 } }}>
        <Box component="span" sx={{ flex: 1, minWidth: 0 }}>
          <Box component="span" sx={{ display: 'block', fontSize: 12, lineHeight: '16px', color: tokens.ink2 }}>{label}</Box>
          <Box component="span" sx={{ display: 'flex', alignItems: 'center', minHeight: 40, fontSize: 18, lineHeight: 1.3 }}>{shown}</Box>
        </Box>
        <Box component="svg" width="22" height="22" viewBox="0 0 22 22" fill="none" stroke="currentColor" strokeWidth="1.3" aria-hidden="true" sx={{ mb: 1.125, flex: 'none' }}>
          <path d="M3 5h16v14H3zM3 9.5h16M7.5 2.5V7M14.5 2.5V7" />
        </Box>
      </Box>
      <Popover open={!!anchor} anchorEl={anchor} onClose={() => setAnchor(null)} anchorOrigin={{ vertical: 'bottom', horizontal: 'right' }}
        transformOrigin={{ vertical: 'top', horizontal: 'right' }}
        slotProps={{ paper: { role: 'dialog', 'aria-label': label, sx: { mt: 1.5, borderRadius: '24px', boxShadow: '0 24px 64px -16px rgba(16,48,42,.34), 0 0 0 1px rgba(16,48,42,.06)' } } }}>
        <Calendar {...calendar} onPick={(a, b) => { setAnchor(null); onPick(a, b); }} />
      </Popover>
    </>
  );
}
