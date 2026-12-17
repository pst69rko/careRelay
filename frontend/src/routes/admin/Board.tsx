import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Link as RouterLink } from 'react-router';
import {
  Alert, Box, Button, Chip, FormControlLabel, Paper, Radio, RadioGroup, Stack, TextField, Typography,
} from '@mui/material';
import { api } from '../../api/client';
import type { Board as BoardData, BoardItem } from '../../api/types';
import { useAction } from '../../api/useAction';
import { ConfirmDialog, ErrorNote, Loading, PageHeader, Stat, StatusChip, errorText, humanize } from '../../components/ui';
import { dayLabel, timeIst, todayIst } from '../../time/ist';
import { tokens } from '../../theme';

const TILE: Record<string, [string, string]> = {
  AVAILABLE: [tokens.avail, tokens.avail2], HELD: [tokens.held, tokens.held2], OFFERED: [tokens.hot, tokens.hot2],
  BOOKED: [tokens.brand, tokens.brand2], RECOVERY: [tokens.hot, '#fff'], REVIEW: [tokens.review, tokens.review2],
  BLOCKED: [tokens.block, tokens.block2],
};

/**
 * /admin/board (F31, F22, F23): the reception day ribbon. One row per doctor, one tile per time, coloured by
 * state. Selecting a booked tile opens the actions allowed now (check in, undo, no-show, left unseen).
 */
export function Board() {
  const [date, setDate] = useState(todayIst());
  const board = useQuery({ queryKey: ['board', date], queryFn: () => api<BoardData>(`/admin/board?date=${date}`) });
  const [sel, setSel] = useState<BoardItem | null>(null);
  const act = useAction({ invalidate: [['board']], onSuccess: () => setSel(null) });
  const [leftOpen, setLeftOpen] = useState(false);

  return (
    <>
      <PageHeader title="Front desk" intro="Every time for the day, by doctor. Free times are green, offers magenta, review blue."
        actions={<>
          <TextField type="date" size="small" label="Day" value={date} onChange={(e) => setDate(e.target.value)}
            slotProps={{ inputLabel: { shrink: true } }} />
          <Button component={RouterLink} to="/find" variant="contained">Book for a patient</Button>
        </>} />
      {board.data && (
        <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap', mb: 3 }}>
          <Stat label="Open call tasks" value={board.data.openTasks} hint={<RouterLink to="/admin/tasks">Open tasks</RouterLink>} />
          <Stat label="Open disruption cases" value={board.data.openCases} hint={<RouterLink to="/admin/cases">Open cases</RouterLink>} />
          <Stat label="Times to review" value={board.data.reviewVacancies} hint={<RouterLink to="/admin/vacancies">Review queue</RouterLink>} />
          <Stat label="Active holds" value={board.data.activeHolds} />
        </Stack>
      )}
      {board.isLoading && <Loading />}
      <ErrorNote error={board.error} onRetry={() => board.refetch()} />
      {board.data?.doctors.map((d) => (
        <Box key={d.doctorId} component="section" sx={{ mb: 3 }}>
          <Typography variant="h2" sx={{ mb: 1 }}>{d.doctorName} · {dayLabel(date)}</Typography>
          <Box role="list" sx={{ display: 'grid', gap: 1, gridTemplateColumns: 'repeat(auto-fill, minmax(150px, 1fr))' }}>
            {d.items.length === 0 && <Typography color="text.secondary">No times on this day.</Typography>}
            {d.items.map((it) => {
              const st = it.visit?.status ?? it.slotStatus;
              const [fg, bg] = TILE[it.slotStatus] ?? [tokens.done, tokens.done2];
              return (
                <Paper key={it.slotId} role="listitem" component="button" onClick={() => setSel(it)}
                  aria-label={`${timeIst(it.startAt)} ${humanize(st)} ${it.visit?.patientAlias ?? ''}`}
                  sx={{ p: 1.25, textAlign: 'left', cursor: 'pointer', borderLeft: `5px solid ${fg}`, bgcolor: bg,
                    font: 'inherit', outlineOffset: 2, '&:focus-visible': { outline: `3px solid ${tokens.hot}` } }}>
                  <Typography sx={{ fontWeight: 800, color: fg }}>{timeIst(it.startAt)}</Typography>
                  <Typography variant="body2" noWrap>{it.visit?.patientAlias ?? it.reservation?.patientAlias ?? humanize(it.slotStatus)}</Typography>
                  <Typography variant="caption" color="text.secondary">
                    {it.visit ? humanize(it.visit.status) : it.reservation ? `${humanize(it.reservation.kind)} until ${timeIst(it.reservation.expiresAt)}` : ''}
                  </Typography>
                  {it.flags.filter((f) => f !== 'NEXT').map((f) => <Chip key={f} size="small" label={humanize(f)} sx={{ mt: 0.5, mr: 0.5 }} />)}
                </Paper>
              );
            })}
          </Box>
        </Box>
      ))}

      <ConfirmDialog open={!!sel && !leftOpen} title={sel ? `${timeIst(sel.startAt)} IST` : ''} confirmLabel="Close"
        onClose={() => setSel(null)} onConfirm={() => setSel(null)}>
        {sel && <SlotActions item={sel} busy={act.isPending} onAct={(target) => sel.visit && act.mutate({
          path: `/appointments/${sel.visit.id}/transition`, json: { targetState: target, version: sel.visit.version } })}
          onLeft={() => setLeftOpen(true)} />}
        {act.isError && <Alert severity="error" sx={{ mt: 2 }}>{errorText(act.error)}</Alert>}
      </ConfirmDialog>
      <LeftUnseenDialog open={leftOpen} onClose={() => setLeftOpen(false)} onConfirm={() => {
        if (sel?.visit) act.mutate({ path: `/appointments/${sel.visit.id}/transition`, json: { targetState: 'LEFT_UNSEEN', version: sel.visit.version } });
        setLeftOpen(false);
      }} />
    </>
  );
}

function SlotActions({ item, onAct, onLeft, busy }: { item: BoardItem; onAct: (t: string) => void; onLeft: () => void; busy: boolean }) {
  const v = item.visit;
  return (
    <Box>
      <Stack direction="row" sx={{ gap: 1, mb: 2, flexWrap: 'wrap' }}>
        <StatusChip status={item.slotStatus} />
        {v && <StatusChip status={v.status} />}
        {item.vacancy && <StatusChip status={item.vacancy.status} label={`Vacancy: ${humanize(item.vacancy.status)}`} />}
      </Stack>
      {v ? (
        <>
          <Typography><b>{v.patientAlias}</b> · {v.referenceCode} · booked by {humanize(v.bookingChannel)}</Typography>
          <Stack direction="row" sx={{ gap: 1, mt: 2, flexWrap: 'wrap' }}>
            {v.status === 'BOOKED' && <Button variant="contained" disabled={busy || !item.flags.includes('CHECKIN_OPEN')} onClick={() => onAct('CHECKED_IN')}>Check in</Button>}
            {v.status === 'CHECKED_IN' && <Button disabled={busy} onClick={() => onAct('BOOKED')}>Undo check-in</Button>}
            {v.status === 'CHECKED_IN' && <Button color="error" disabled={busy} onClick={onLeft}>Left without being seen</Button>}
            {v.status === 'BOOKED' && <Button color="error" disabled={busy || !item.flags.includes('OUTCOME_UNKNOWN')} onClick={() => onAct('NO_SHOW')}>Record no-show</Button>}
            <Button component={RouterLink} to={`/visits/${v.id}`}>Open visit</Button>
          </Stack>
          {v.status === 'BOOKED' && !item.flags.includes('CHECKIN_OPEN') && !item.flags.includes('OUTCOME_UNKNOWN') && (
            <Typography variant="body2" color="text.secondary" sx={{ mt: 1 }}>Check-in opens 30 minutes before the start.</Typography>
          )}
        </>
      ) : item.reservation ? (
        <Typography>{humanize(item.reservation.kind)} for {item.reservation.patientAlias} until {timeIst(item.reservation.expiresAt)} IST.</Typography>
      ) : (
        <Typography color="text.secondary">{item.slotStatus === 'AVAILABLE' ? 'Free. Use "Book for a patient" to book it.' : humanize(item.slotStatus)}</Typography>
      )}
    </Box>
  );
}

function LeftUnseenDialog({ open, onClose, onConfirm }: { open: boolean; onClose: () => void; onConfirm: () => void }) {
  const [why, setWhy] = useState('PATIENT_LEFT');
  return (
    <ConfirmDialog open={open} title="Patient left without being seen?" confirmLabel="Record" danger onClose={onClose} onConfirm={onConfirm}>
      <RadioGroup value={why} onChange={(e) => setWhy(e.target.value)}>
        <FormControlLabel value="PATIENT_LEFT" control={<Radio />} label="Patient chose to leave" />
      </RadioGroup>
    </ConfirmDialog>
  );
}
