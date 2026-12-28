import { useEffect, useId, useState, type ReactNode } from 'react';
import {
  Alert, Box, Button, CircularProgress, Dialog, Drawer, FormControlLabel, IconButton, MenuItem, Radio, RadioGroup, Stack,
  TextField, ToggleButton, ToggleButtonGroup, Typography, type SxProps, type Theme,
} from '@mui/material';
import { NavLink } from 'react-router';
import { ApiError } from '../api/client';
import { serverNow } from '../time/ist';
import { DISPLAY, tokens } from '../theme';
import type { Tone } from '../words';

/** Marcellus, for times and large figures. */
export const display = { fontFamily: DISPLAY, fontWeight: 400, lineHeight: 1.05, letterSpacing: '-0.01em' } as const;

export function PageHeader({ title, intro, actions, tight }: {
  title: ReactNode; intro?: ReactNode; actions?: ReactNode; tight?: boolean;
}) {
  return (
    <Stack direction="row" sx={{ justifyContent: 'space-between', alignItems: 'flex-end', flexWrap: 'wrap', gap: 3,
      mb: tight ? 3.5 : { xs: 4, sm: 6 } }}>
      <Box>
        <Typography variant="h1">{title}</Typography>
        {intro && <Typography color="textSecondary" sx={{ mt: 1.5, maxWidth: '58ch', fontSize: 17 }}>{intro}</Typography>}
      </Box>
      {actions && <Stack direction="row" sx={{ gap: 2, rowGap: 1.5, columnGap: 4, flexWrap: 'wrap', alignItems: 'flex-end' }}>{actions}</Stack>}
    </Stack>
  );
}

/** The two or three pages that share a menu entry. A count is shown only when something is waiting. */
export function SectionTabs({ items }: { items: { to: string; label: string; count?: number }[] }) {
  return (
    <Box component="nav" aria-label="Section" sx={{ display: 'flex', flexWrap: 'wrap', columnGap: { xs: 2.5, sm: 4 }, mb: 4.5 }}>
      {items.map((t) => (
        <Box key={t.to} component={NavLink} to={t.to} sx={tabSx}>
          {t.label}
          {!!t.count && <Box component="span" sx={{ fontSize: 14, color: tokens.rose }}>{t.count}</Box>}
        </Box>
      ))}
    </Box>
  );
}

export const tabSx: SxProps<Theme> = {
  font: 'inherit', fontSize: 17, background: 'none', border: 0, p: 0, minHeight: 44, display: 'inline-flex', alignItems: 'center',
  gap: 1, color: tokens.ink2, cursor: 'pointer', textDecoration: 'none', borderBottom: '1px solid transparent', whiteSpace: 'nowrap',
  '&:hover': { color: tokens.ink },
  '&.active, &[aria-pressed=true]': { color: tokens.ink, borderBottomColor: tokens.ink },
  '&:focus-visible': { outline: `2px solid ${tokens.rose}`, outlineOffset: 3 },
};

/** Two views of the same list, on one page. */
export function TextTabs<T extends string>({ value, options, onChange, sx }: {
  value: T; options: [T, string][]; onChange: (v: T) => void; sx?: SxProps<Theme>;
}) {
  return (
    <Box sx={[{ display: 'flex', flexWrap: 'wrap', columnGap: 4 }, ...(Array.isArray(sx) ? sx : [sx])]}>
      {options.map(([v, label]) => (
        <Box key={v} component="button" type="button" aria-pressed={v === value} onClick={() => onChange(v)} sx={tabSx}>{label}</Box>
      ))}
    </Box>
  );
}

export function Segmented<T extends string>({ value, options, onChange, label }: {
  value: T; options: [T, string][]; onChange: (v: T) => void; label: string;
}) {
  return (
    <ToggleButtonGroup exclusive value={value} onChange={(_, v) => v && onChange(v)} aria-label={label}>
      {options.map(([v, text]) => <ToggleButton key={v} value={v}>{text}</ToggleButton>)}
    </ToggleButtonGroup>
  );
}

export function Loading({ label = 'Loading' }: { label?: string }) {
  return (
    <Box sx={{ display: 'grid', placeItems: 'center', minHeight: 160 }}>
      <CircularProgress aria-label={label} size={32} thickness={2.5} />
    </Box>
  );
}

export function errorText(e: unknown, fallback = 'Something went wrong.'): string {
  if (e instanceof ApiError) {
    const fields = e.fieldErrors.map((f) => `${f.field}: ${f.message}`).join('; ');
    return fields ? `${e.message} (${fields})` : e.message;
  }
  return fallback;
}

export function ErrorNote({ error, onRetry }: { error: unknown; onRetry?: () => void }) {
  if (!error) return null;
  return (
    <Alert severity="error" sx={{ my: 2 }} action={onRetry && <Button variant="text" color="error" onClick={onRetry}>Retry</Button>}>
      {errorText(error)}
    </Alert>
  );
}

export function Empty({ title, children }: { title: string; children?: ReactNode }) {
  return (
    <Box sx={{ py: 4, maxWidth: '58ch' }}>
      <Typography variant="h3" component="h2" sx={{ fontSize: 24 }}>{title}</Typography>
      {children && <Box sx={{ mt: 1, color: 'text.secondary' }}>{children}</Box>}
    </Box>
  );
}

/** A list on hairlines instead of a stack of boxes. */
export function Rows({ children, open, label }: { children: ReactNode; open?: boolean; label?: string }) {
  return (
    <Box component="ul" aria-label={label} sx={{ listStyle: 'none', m: 0, p: 0, borderTop: open ? 0 : `1px solid ${tokens.line}` }}>{children}</Box>
  );
}

export function Row({ children, sx }: { children: ReactNode; sx?: SxProps<Theme> }) {
  return (
    <Box component="li" sx={[{ display: 'flex', flexWrap: 'wrap', columnGap: 4, rowGap: 1.5, alignItems: 'center', py: 3,
      borderBottom: `1px solid ${tokens.line}` }, ...(Array.isArray(sx) ? sx : [sx])]}>
      {children}
    </Box>
  );
}

/** A small mark and a word, instead of a coloured badge. */
export function Status({ word: [label, tone], wrap }: { word: [string, Tone]; wrap?: boolean }) {
  return (
    <Box component="span" sx={{ display: 'inline-flex', alignItems: 'center', gap: 1, fontSize: 15, whiteSpace: wrap ? 'normal' : 'nowrap',
      '&::before': { content: '""', width: 9, height: 9, borderRadius: '50%', flex: 'none', boxSizing: 'border-box',
        bgcolor: tone === 'on' ? tokens.pine : tone === 'warn' ? tokens.rose : 'transparent',
        border: tone === 'quiet' ? `1.5px solid ${tokens.ink2}` : 0 } }}>
      {label}
    </Box>
  );
}

/** Seconds left until an instant, by server time (never the device clock), updated every second. */
export function useSecondsLeft(until: string | null | undefined): number {
  const calc = () => (until ? Math.max(0, Math.floor((new Date(until).getTime() - serverNow().getTime()) / 1000)) : 0);
  const [left, setLeft] = useState(calc);
  useEffect(() => {
    setLeft(calc());
    const t = setInterval(() => setLeft(calc()), 1000);
    return () => clearInterval(t);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [until]);
  return left;
}

export function formatLeft(seconds: number): string {
  const m = Math.floor(seconds / 60);
  if (m >= 60) return `${Math.floor(m / 60)} h ${m % 60} min`;
  return `${m}:${String(seconds % 60).padStart(2, '0')}`;
}

/** A deadline inside a sentence or a row, in rosewood. */
export function TimeLeft({ until, sx }: { until: string; sx?: SxProps<Theme> }) {
  const left = useSecondsLeft(until);
  return (
    <Box component="span" role="timer" sx={[{ color: tokens.rose, fontVariantNumeric: 'tabular-nums' }, ...(Array.isArray(sx) ? sx : [sx])]}>
      {formatLeft(left)}
    </Box>
  );
}

const mark = (i: number, count: number, c: number, inner: number, outer: number) => {
  const a = ((i / count) * 360 - 90) * (Math.PI / 180);
  const p = (r: number) => `${(c + r * Math.cos(a)).toFixed(1)} ${(c + r * Math.sin(a)).toFixed(1)}`;
  return `M${p(inner)}L${p(outer)}`;
};

/** The countdown: a watch dial whose sixty marks go out as the time runs down. Announced once a minute. */
export function Dial({ until, total, caption, dark }: { until: string; total: number; caption: string; dark?: boolean }) {
  const left = useSecondsLeft(until);
  const lit = Math.min(60, Math.ceil((60 * left) / total));
  const marks = Array.from({ length: 60 }, (_, i) => mark(i, 60, 130, i % 5 === 0 ? 106 : 113, 125));
  return (
    <Box role="timer" aria-live={left % 60 === 0 ? 'polite' : 'off'} sx={{ width: 260, height: 260, position: 'relative', mx: 'auto' }}>
      <svg width="260" height="260" viewBox="0 0 260 260" aria-hidden="true" fill="none">
        <path d={marks.slice(lit).join('')} stroke={dark ? '#5E8375' : tokens.edge} strokeWidth="1.5" />
        <path d={marks.slice(0, lit).join('')} stroke={dark ? '#fff' : tokens.rose} strokeWidth="2.5" />
      </svg>
      <Box sx={{ position: 'absolute', inset: 0, display: 'flex', flexDirection: 'column', alignItems: 'center', justifyContent: 'center' }}>
        <Box component="span" sx={{ ...display, fontSize: 60 }}>{formatLeft(left)}</Box>
        <Box component="span" sx={{ fontSize: 14, mt: 0.75 }}>{caption}</Box>
      </Box>
    </Box>
  );
}

/** The same marks used as a gauge: `lit` of `count`. */
export function TickGauge({ lit, count, label, sx }: { lit: number; count: number; label: string; sx?: SxProps<Theme> }) {
  const marks = Array.from({ length: count }, (_, i) => mark(i, count, 300, 214, 290));
  return (
    <Box component="svg" viewBox="0 0 600 600" role="img" aria-label={label} sx={sx} fill="none">
      <path d={marks.slice(lit).join('')} stroke="#4F7B6B" strokeWidth="7" />
      <path d={marks.slice(0, lit).join('')} stroke="#fff" strokeWidth="7" />
    </Box>
  );
}

/** Part of a clock face behind the sign-in and next-visit panels. Decoration only. */
export function ClockFace({ hands, sx }: { hands?: boolean; sx?: SxProps<Theme> }) {
  const ring = Array.from({ length: 240 }, (_, i) => i);
  const minor = ring.filter((i) => i % 20).map((i) => mark(i, 240, 420, 372, 400)).join('');
  const major = ring.filter((i) => i % 20 === 0).map((i) => mark(i, 240, 420, 354, 400)).join('');
  const hour = (h: number) => { const a = ((h * 30 - 90) * Math.PI) / 180; return { x: 420 + 318 * Math.cos(a), y: 431 + 318 * Math.sin(a) }; };
  return (
    <Box component="svg" viewBox="0 0 840 840" aria-hidden="true" fill="none" sx={[{ position: 'absolute', pointerEvents: 'none' }, ...(Array.isArray(sx) ? sx : [sx])]}>
      <path d={minor} stroke={hands ? '#6D9484' : '#4A7566'} strokeWidth="1.3" />
      <path d={major} stroke={hands ? '#DDEBE2' : '#7FA595'} strokeWidth="1.8" />
      {hands && <>
        <g fill={tokens.onPine} fontFamily={DISPLAY} fontSize="32" textAnchor="middle">
          {Array.from({ length: 12 }, (_, i) => <text key={i} {...hour(i + 1)}>{i + 1}</text>)}
        </g>
        <path d="M420 420L271 334M420 420L441 180" stroke="#fff" strokeWidth="2.5" />
        <circle cx="420" cy="420" r="7" fill="#fff" />
      </>}
    </Box>
  );
}

/** The one deep-green panel a page may have. */
export function Hero({ children, sx }: { children: ReactNode; sx?: SxProps<Theme> }) {
  return (
    <Box component="section" sx={[{ bgcolor: tokens.pine, color: '#fff', borderRadius: { xs: '24px', sm: '32px' }, position: 'relative',
      overflow: 'hidden', px: { xs: 3, sm: 6 }, py: { xs: 3.5, sm: 6 } }, ...(Array.isArray(sx) ? sx : [sx])]}>
      {children}
    </Box>
  );
}

/** Buttons that sit on pine. */
export const onPine: SxProps<Theme> = { bgcolor: '#fff', color: tokens.ink, '&:hover': { bgcolor: tokens.celadon2 },
  '&.Mui-disabled': { bgcolor: 'rgba(255,255,255,.5)', color: tokens.ink } };
export const onPineLink: SxProps<Theme> = { color: '#fff', textDecorationColor: tokens.onPine };

function CloseButton({ onClose }: { onClose: () => void }) {
  return (
    <IconButton aria-label="Close" onClick={onClose} sx={{ bgcolor: tokens.celadon2, flex: 'none' }}>
      <svg width="14" height="14" viewBox="0 0 14 14" stroke="currentColor" strokeWidth="1.5" aria-hidden="true"><path d="M1 1l12 12M13 1L1 13" /></svg>
    </IconButton>
  );
}

function TitleBar({ id, title, onClose, size = 34 }: { id: string; title: string; onClose?: () => void; size?: number }) {
  return (
    <Stack direction="row" sx={{ justifyContent: 'space-between', alignItems: 'flex-start', gap: 2 }}>
      <Typography variant="h2" id={id} sx={{ fontSize: { xs: Math.min(size, 28), sm: size } }}>{title}</Typography>
      {onClose && <CloseButton onClose={onClose} />}
    </Stack>
  );
}

/** Details and forms open at the side, so the page underneath stays as it was. */
export function SidePanel({ title, onClose, children, width = 480 }: {
  title: string; onClose: () => void; children: ReactNode; width?: number;
}) {
  const id = useId();
  return (
    <Drawer anchor="right" open onClose={onClose} slotProps={{ paper: { role: 'dialog', 'aria-modal': true, 'aria-labelledby': id, sx: {
      bgcolor: tokens.paper, width: '100%', maxWidth: { sm: width }, p: { xs: '28px 24px', sm: 5 }, top: { xs: 56, sm: 0 }, height: { xs: 'calc(100% - 56px)', sm: '100%' },
      borderRadius: { xs: '28px 28px 0 0', sm: '28px 0 0 28px' }, boxSizing: 'border-box' } } }}>
      <TitleBar id={id} title={title} onClose={onClose} />
      {children}
    </Drawer>
  );
}

/** A short question or choice in the middle of the screen. */
export function Popup({ title, onClose, children, width = 520, closable = true }: {
  title: string; onClose: () => void; children: ReactNode; width?: number; closable?: boolean;
}) {
  const id = useId();
  return (
    <Dialog open onClose={onClose} aria-labelledby={id} fullWidth slotProps={{ paper: { sx: { maxWidth: width } } }}>
      <TitleBar id={id} title={title} onClose={closable ? onClose : undefined} />
      {children}
    </Dialog>
  );
}

export function ConfirmPopup({ title, children, confirmLabel, keepLabel, onConfirm, onClose, busy }: {
  title: string; children?: ReactNode; confirmLabel: string; keepLabel: string; onConfirm: () => void; onClose: () => void; busy?: boolean;
}) {
  return (
    <Popup title={title} onClose={onClose} closable={false}>
      <Box sx={{ mt: 1.5 }}>{children}</Box>
      <Stack direction="row" sx={{ mt: 3.5, gap: 1.5, flexWrap: 'wrap' }}>
        <Button variant="contained" color="error" disabled={busy} onClick={onConfirm}>{confirmLabel}</Button>
        <Button variant="outlined" onClick={onClose}>{keepLabel}</Button>
      </Stack>
    </Popup>
  );
}

/** Radio choices on hairlines. */
export function Choices({ value, options, onChange, label }: {
  value: string; options: [string, string][]; onChange: (v: string) => void; label: string;
}) {
  return (
    <RadioGroup value={value} onChange={(e) => onChange(e.target.value)} aria-label={label}>
      {options.map(([v, text]) => (
        <FormControlLabel key={v} value={v} label={text} control={<Radio />}
          sx={{ m: 0, ml: -1.25, minHeight: 52, borderBottom: `1px solid ${tokens.line}` }} />
      ))}
    </RadioGroup>
  );
}

/** A drop-down with its label above and only a line under it. `bare` drops the line, for the search bar. */
export function Pick({ label, value, options, onChange, bare, disabled, sx }: {
  label: string; value: string; options: [string, string][]; onChange: (v: string) => void; bare?: boolean; disabled?: boolean;
  sx?: SxProps<Theme>;
}) {
  return (
    <TextField select fullWidth label={label} value={options.some(([v]) => v === value) ? value : ''} disabled={disabled} sx={sx}
      onChange={(e) => onChange(e.target.value)}
      slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true }, input: bare ? { disableUnderline: true } : {} }}>
      {options.map(([v, text]) => <MenuItem key={v} value={v}>{text}</MenuItem>)}
    </TextField>
  );
}

/** Half-hour (or finer) times of the day. A value outside the steps is kept as its own option. */
export function TimePick({ label, value, onChange, step = 30, extra = [], bare }: {
  label: string; value: string; onChange: (v: string) => void; step?: number; extra?: [string, string][]; bare?: boolean;
}) {
  const steps = Array.from({ length: Math.floor((16 * 60) / step) + 1 }, (_, i) => {
    const m = 6 * 60 + i * step;
    return `${String(Math.floor(m / 60)).padStart(2, '0')}:${String(m % 60).padStart(2, '0')}`;
  });
  const known = extra.some(([v]) => v === value) || steps.includes(value);
  const times = known ? steps : [...steps, value].sort();
  return <Pick label={label} value={value} onChange={onChange} bare={bare} options={[...extra, ...times.map((t): [string, string] => [t, t])]} />;
}

/** Label and value pairs in a side panel. */
export function Facts({ rows }: { rows: [string, ReactNode][] }) {
  return (
    <Box component="dl" sx={{ display: 'grid', gridTemplateColumns: 'auto 1fr', gap: '12px 32px', my: 3.5 }}>
      {rows.map(([k, v]) => [
        <Box component="dt" key={k} sx={{ color: 'text.secondary' }}>{k}</Box>,
        <Box component="dd" key={k + 'v'} sx={{ m: 0 }}>{v}</Box>,
      ])}
    </Box>
  );
}

/** A time you can take. */
export function TimePill({ time, label, onClick, disabled }: { time: string; label: string; onClick: () => void; disabled?: boolean }) {
  return (
    <Button variant="outlined" aria-label={label} onClick={onClick} disabled={disabled}
      sx={{ ...display, fontSize: 22, minHeight: 52, minWidth: 104, '&:hover': { bgcolor: tokens.pine, borderColor: tokens.pine, color: '#fff' } }}>
      {time}
    </Button>
  );
}

/** Tables scroll sideways inside their own box on small screens. */
export function TableBox({ children, minWidth = 720 }: { children: ReactNode; minWidth?: number }) {
  return <Box sx={{ overflowX: 'auto' }}><Box sx={{ minWidth }}>{children}</Box></Box>;
}
