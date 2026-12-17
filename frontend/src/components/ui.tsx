import { useEffect, useState, type ReactNode } from 'react';
import {
  Alert, Box, Button, Chip, CircularProgress, Dialog, DialogActions, DialogContent, DialogTitle, Paper, Stack,
  Typography,
} from '@mui/material';
import { ApiError } from '../api/client';
import { serverNow } from '../time/ist';
import { tokens } from '../theme';

export function PageHeader({ title, intro, actions }: { title: string; intro?: ReactNode; actions?: ReactNode }) {
  return (
    <Stack direction="row" sx={{ justifyContent: 'space-between', alignItems: 'flex-end', flexWrap: 'wrap', gap: 2, mb: 3 }}>
      <Box>
        <Typography variant="h1">{title}</Typography>
        {intro && <Typography color="text.secondary" sx={{ mt: 1, maxWidth: '66ch' }}>{intro}</Typography>}
      </Box>
      {actions && <Stack direction="row" sx={{ gap: 1, flexWrap: 'wrap' }}>{actions}</Stack>}
    </Stack>
  );
}

export function Loading({ label = 'Loading' }: { label?: string }) {
  return (
    <Box sx={{ display: 'grid', placeItems: 'center', minHeight: 160 }}>
      <CircularProgress aria-label={label} />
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
    <Alert severity="error" sx={{ my: 2 }} action={onRetry && <Button color="inherit" onClick={onRetry}>Retry</Button>}>
      {errorText(error)}
    </Alert>
  );
}

export function Empty({ title, children }: { title: string; children?: ReactNode }) {
  return (
    <Paper sx={{ p: 4, textAlign: 'left' }}>
      <Typography variant="h2">{title}</Typography>
      {children && <Box sx={{ mt: 1, color: 'text.secondary', maxWidth: '62ch' }}>{children}</Box>}
    </Paper>
  );
}

const STATUS_STYLE: Record<string, [string, string]> = {
  AVAILABLE: [tokens.avail, tokens.avail2],
  BOOKED: [tokens.brand, tokens.brand2],
  CHECKED_IN: [tokens.avail, tokens.avail2],
  IN_PROGRESS: [tokens.avail, tokens.avail2],
  COMPLETED: [tokens.done, tokens.done2],
  HELD: [tokens.held, tokens.held2],
  OFFERED: [tokens.hot, tokens.hot2],
  PENDING: [tokens.hot, tokens.hot2],
  RECOVERY: [tokens.hot, tokens.hot2],
  REVIEW: [tokens.review, tokens.review2],
  BLOCKED: [tokens.block, tokens.block2],
  DISRUPTED: [tokens.block, tokens.block2],
  OPEN: [tokens.hot, tokens.hot2],
  ACTIVE: [tokens.avail, tokens.avail2],
  ACCEPTED: [tokens.avail, tokens.avail2],
  FILLED: [tokens.avail, tokens.avail2],
  WAITING: [tokens.held, tokens.held2],
  FAILED: [tokens.block, tokens.block2],
  NO_SHOW: [tokens.block, tokens.block2],
};

export function StatusChip({ status, label }: { status: string; label?: string }) {
  const [fg, bg] = STATUS_STYLE[status] ?? [tokens.done, tokens.done2];
  return (
    <Chip size="small" label={label ?? humanize(status)}
      sx={{ color: fg, bgcolor: bg, fontWeight: 700, border: `1px solid ${fg}33` }} />
  );
}

export function humanize(code: string | null | undefined): string {
  if (!code) return '';
  const s = code.toLowerCase().replace(/_/g, ' ');
  return s.charAt(0).toUpperCase() + s.slice(1);
}

/** Seconds left until an instant, by server time (never the device clock), updated every second. */
export function useSecondsLeft(until: string | undefined): number {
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
  const s = seconds % 60;
  return `${m}:${String(s).padStart(2, '0')}`;
}

/** The deadline countdown: magenta, tabular digits, announced politely once a minute for screen readers. */
export function Countdown({ until, label = 'Time left' }: { until: string; label?: string }) {
  const left = useSecondsLeft(until);
  return (
    <Box role="timer" aria-live={left % 60 === 0 ? 'polite' : 'off'}
      sx={{ display: 'inline-flex', alignItems: 'baseline', gap: 1, px: 2, py: 1, borderRadius: '12px',
        bgcolor: left > 0 ? tokens.hot2 : tokens.done2, color: left > 0 ? tokens.hot : tokens.done }}>
      <Typography component="span" variant="body2" sx={{ fontWeight: 700 }}>{left > 0 ? label : 'Ended'}</Typography>
      <Typography component="span" sx={{ fontSize: 28, fontWeight: 800, fontVariantNumeric: 'tabular-nums' }}>
        {formatLeft(left)}
      </Typography>
    </Box>
  );
}

export function ConfirmDialog({ open, title, children, confirmLabel, onConfirm, onClose, busy, danger }: {
  open: boolean; title: string; children: ReactNode; confirmLabel: string; onConfirm: () => void;
  onClose: () => void; busy?: boolean; danger?: boolean;
}) {
  return (
    <Dialog open={open} onClose={onClose} aria-labelledby="confirm-title" maxWidth="sm" fullWidth>
      <DialogTitle id="confirm-title">{title}</DialogTitle>
      <DialogContent>{children}</DialogContent>
      <DialogActions sx={{ px: 3, pb: 2 }}>
        <Button onClick={onClose}>Keep as is</Button>
        <Button variant="contained" color={danger ? 'error' : 'primary'} onClick={onConfirm} disabled={busy}>
          {confirmLabel}
        </Button>
      </DialogActions>
    </Dialog>
  );
}

export function Stat({ label, value, hint }: { label: string; value: ReactNode; hint?: ReactNode }) {
  return (
    <Paper sx={{ p: 2.5, minWidth: 180, flex: '1 1 180px' }}>
      <Typography variant="body2" color="text.secondary" sx={{ fontWeight: 600 }}>{label}</Typography>
      <Typography sx={{ fontSize: 32, fontWeight: 800, color: tokens.brand, fontVariantNumeric: 'tabular-nums' }}>
        {value}
      </Typography>
      {hint && <Typography variant="body2" color="text.secondary">{hint}</Typography>}
    </Paper>
  );
}
