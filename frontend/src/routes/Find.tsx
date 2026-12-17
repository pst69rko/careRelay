import { useInfiniteQuery, useQuery } from '@tanstack/react-query';
import { useNavigate, useSearchParams } from 'react-router';
import { useState } from 'react';
import { useAction } from '../api/useAction';
import { useMe } from '../auth/useMe';
import { PatientPicker } from '../components/PatientPicker';
import {
  Alert, Box, Button, ButtonBase, CircularProgress, MenuItem, Paper, Stack, TextField, Typography,
} from '@mui/material';
import { api, ApiError } from '../api/client';
import type { Doctor, Hold, PatientSummary, SlotPage, Specialty } from '../api/types';
import { dayLabel, groupByIstDate, nextIstDates, shortDay, timeIst } from '../time/ist';
import { tokens } from '../theme';

/**
 * /find (F12, F13): filter by specialty, doctor and clinic-local day. Only free times that start at least
 * 20 minutes from now are listed. An empty result is normal and offers the waiting list.
 */
export function Find() {
  const [params, setParams] = useSearchParams();
  const specialtyId = params.get('specialtyId') ?? '';
  const doctorId = params.get('doctorId') ?? '';
  const date = params.get('date') ?? '';
  const moveFrom = params.get('moveFrom') ?? '';
  const caseId = params.get('caseId') ?? '';
  const { data: me } = useMe();
  const isAdmin = me?.role === 'ADMIN';
  const navigate = useNavigate();
  const [patient, setPatient] = useState<PatientSummary | null>(null);
  const forPatientId = params.get('patientId') ?? patient?.id ?? '';
  const hold = useAction<Hold>({ onSuccess: (h) => navigate(`/find/hold/${h.holdId}`) });
  const pick = (slotId: string) => {
    if (isAdmin && !forPatientId) return;
    hold.mutate({
      path: '/holds',
      json: { slotId, priorVisitId: moveFrom || undefined, caseId: caseId || undefined,
        patientId: isAdmin ? forPatientId : undefined },
    });
  };

  const setFilter = (key: string, value: string) => {
    const next = new URLSearchParams(params);
    if (value) next.set(key, value);
    else next.delete(key);
    if (key === 'specialtyId') next.delete('doctorId');
    setParams(next, { replace: true });
  };

  const specialties = useQuery({ queryKey: ['specialties'], queryFn: () => api<Specialty[]>('/specialties') });
  const doctors = useQuery({
    queryKey: ['doctors', specialtyId],
    queryFn: () => api<Doctor[]>('/doctors' + (specialtyId ? `?specialtyId=${specialtyId}` : '')),
  });

  const slots = useInfiniteQuery({
    queryKey: ['slots', { specialtyId, doctorId, date }],
    initialPageParam: '',
    queryFn: ({ pageParam }) => {
      const q = new URLSearchParams();
      if (specialtyId) q.set('specialtyId', specialtyId);
      if (doctorId) q.set('doctorId', doctorId);
      if (date) q.set('date', date);
      if (pageParam) q.set('cursor', pageParam);
      return api<SlotPage>('/slots?' + q.toString());
    },
    getNextPageParam: (last) => last.nextCursor ?? undefined,
  });

  const items = slots.data?.pages.flatMap((p) => p.items) ?? [];
  const groups = groupByIstDate(items);
  const days = nextIstDates(7);
  const doctorName = doctors.data?.find((d) => d.id === doctorId)?.displayName;

  return (
    <>
      <Typography variant="h1">{moveFrom ? 'Choose a new time' : 'Find a time'}</Typography>
      <Typography color="text.secondary" sx={{ mt: 1, maxWidth: '62ch' }}>
        Times shown are free right now and start at least 20 minutes from now. All times are clinic time (IST).
        {moveFrom && ' Your current visit stays booked until you confirm the new time.'}
      </Typography>
      {isAdmin && !params.get('patientId') && (
        <Paper sx={{ mt: 2, p: 2, display: 'flex', gap: 2, alignItems: 'center', flexWrap: 'wrap' }}>
          <Typography sx={{ fontWeight: 700 }}>Booking for</Typography>
          <PatientPicker value={patient} onChange={setPatient} />
          {!patient && <Typography variant="body2" color="text.secondary">Choose the patient first, then a time.</Typography>}
        </Paper>
      )}

      <Paper component="form" role="search" aria-label="Filter times" onSubmit={(e) => e.preventDefault()}
        sx={{ mt: 3, p: 2.5, display: 'flex', flexWrap: 'wrap', gap: 2, alignItems: 'flex-end' }}>
        <TextField select label="Specialty" value={specialtyId} onChange={(e) => setFilter('specialtyId', e.target.value)}
          slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }} sx={{ flex: '1 1 200px' }}>
          <MenuItem value="">Any specialty</MenuItem>
          {specialties.data?.map((s) => <MenuItem key={s.id} value={s.id}>{s.name}</MenuItem>) ?? []}
        </TextField>
        <TextField select label="Doctor" value={doctorId} onChange={(e) => setFilter('doctorId', e.target.value)}
          slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }} sx={{ flex: '1 1 200px' }}>
          <MenuItem value="">Any doctor</MenuItem>
          {doctors.data?.map((d) => <MenuItem key={d.id} value={d.id}>{d.displayName}</MenuItem>) ?? []}
        </TextField>
        <Box component="fieldset" sx={{ border: 0, p: 0, m: 0, flex: '3 1 420px' }}>
          <Typography component="legend" sx={{ fontWeight: 600, fontSize: 15, mb: 0.75 }}>Day</Typography>
          <Stack direction="row" sx={{ flexWrap: 'wrap', gap: 0.75 }}>
            <DayPill label="Any day" active={!date} onClick={() => setFilter('date', '')} />
            {days.map((d) => <DayPill key={d} label={shortDay(d)} active={date === d} onClick={() => setFilter('date', d)} />)}
          </Stack>
        </Box>
      </Paper>

      <Box aria-live="polite" sx={{ mt: 3 }}>
        {slots.isLoading && <CircularProgress aria-label="Loading times" />}
        {slots.isError && (
          <Alert severity="error" action={<Button onClick={() => slots.refetch()}>Retry</Button>}>
            {slots.error instanceof ApiError ? slots.error.message : 'Could not load times.'}
          </Alert>
        )}
        {hold.isError && (
          <Alert severity="warning" sx={{ mb: 2 }} onClose={() => hold.reset()}>
            {hold.error instanceof ApiError ? hold.error.message : 'Could not hold that time.'}
            {hold.error instanceof ApiError && hold.error.code === 'SLOT_TAKEN' && ' Please pick another time.'}
          </Alert>
        )}
      </Box>

      {slots.isSuccess && items.length === 0 && (
        <EmptyState doctorName={doctorName} date={date} onAnyDay={() => setFilter('date', '')}
          onJoin={() => navigate(`/waitlist/new?doctorId=${doctorId}${moveFrom ? `&originalVisitId=${moveFrom}` : ''}`)} />
      )}

      {groups.map(([day, list]) => (
        <Box component="section" key={day} sx={{ mt: 3.5 }} aria-labelledby={`day-${day}`}>
          <Stack direction="row" sx={{ justifyContent: 'space-between', alignItems: 'baseline' }}>
            <Typography variant="h2" id={`day-${day}`}>{dayLabel(day)}</Typography>
            <Typography variant="body2" color="text.secondary">{list.length} {list.length === 1 ? 'time' : 'times'}</Typography>
          </Stack>
          <Box sx={{ mt: 1.5, display: 'grid', gap: 2, gridTemplateColumns: 'repeat(auto-fill, minmax(min(100%, 280px), 1fr))' }}>
            {list.map((s) => (
              <ButtonBase key={s.id} focusRipple onClick={() => pick(s.id)}
                disabled={hold.isPending || (isAdmin && !forPatientId)}
                aria-label={`Hold ${timeIst(s.startAt)} IST with ${s.doctorName}, ${s.durationMinutes} minutes, ${s.location}`}
                sx={{ justifyContent: 'flex-start', textAlign: 'left', gap: 2, p: 2, bgcolor: tokens.paper,
                  border: `1px solid ${tokens.line}`, borderRadius: '14px',
                  '&:hover': { borderColor: tokens.brand }, '&.Mui-focusVisible': { outline: `3px solid ${tokens.hot}` } }}>
                <Typography component="span" sx={{ fontSize: 34, fontWeight: 800, color: tokens.brand, fontVariantNumeric: 'tabular-nums', lineHeight: 1 }}>
                  {timeIst(s.startAt)}
                </Typography>
                <Box component="span" sx={{ display: 'flex', flexDirection: 'column' }}>
                  <b>{s.doctorName}</b>
                  <Typography component="span" variant="body2" color="text.secondary">
                    {s.specialty} · {s.durationMinutes} min · {s.location} · IST
                  </Typography>
                </Box>
              </ButtonBase>
            ))}
          </Box>
        </Box>
      ))}

      {slots.hasNextPage && (
        <Button variant="outlined" sx={{ mt: 3 }} onClick={() => slots.fetchNextPage()} disabled={slots.isFetchingNextPage}>
          Show more times
        </Button>
      )}
    </>
  );
}

function DayPill({ label, active, onClick }: { label: string; active: boolean; onClick: () => void }) {
  return (
    <Button size="small" variant={active ? 'contained' : 'outlined'} aria-pressed={active} onClick={onClick}
      sx={{ minHeight: 44 }}>
      {label}
    </Button>
  );
}

function EmptyState({ doctorName, date, onAnyDay, onJoin }: {
  doctorName?: string; date: string; onAnyDay: () => void; onJoin: () => void;
}) {
  const when = date ? ` on ${dayLabel(date)}` : '';
  return (
    <Paper component="section" sx={{ mt: 3.5, p: 4, display: 'flex', flexWrap: 'wrap', gap: 3, alignItems: 'center' }}>
      <svg width="96" height="96" viewBox="0 0 96 96" aria-hidden="true">
        <rect x="8" y="16" width="80" height="70" rx="10" fill="none" stroke={tokens.brand} strokeWidth="3" />
        <path d="M8 36h80M30 8v16M66 8v16" stroke={tokens.brand} strokeWidth="3" />
        <circle cx="48" cy="60" r="12" fill={tokens.brand2} />
        <path d="M48 53v8l5 3" stroke={tokens.brand} strokeWidth="3" fill="none" />
      </svg>
      <Box sx={{ flex: '1 1 360px' }}>
        <Typography variant="h2">No times match{when}{doctorName ? ` with ${doctorName}` : ''}</Typography>
        <Typography color="text.secondary" sx={{ mt: 1, maxWidth: '62ch' }}>
          {doctorName
            ? `You can join the waiting list for ${doctorName}. When a time opens up, it is offered to people on the list one at a time, in the order they joined.`
            : 'To join a waiting list, first choose a doctor.'}
        </Typography>
        <Stack direction="row" sx={{ mt: 2, gap: 1.5, flexWrap: 'wrap' }}>
          <Button variant="contained" disabled={!doctorName} onClick={onJoin}>
            {doctorName ? `Join the waiting list for ${doctorName}` : 'Join the waiting list'}
          </Button>
          {date && <Button variant="outlined" onClick={onAnyDay}>Try any day</Button>}
        </Stack>
      </Box>
    </Paper>
  );
}
