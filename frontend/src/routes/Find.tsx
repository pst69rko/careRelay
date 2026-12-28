import { useState } from 'react';
import { Link as RouterLink, Outlet, useNavigate, useSearchParams } from 'react-router';
import { useInfiniteQuery, useQuery } from '@tanstack/react-query';
import { Alert, Box, Button, Stack, Typography } from '@mui/material';
import { api, ApiError } from '../api/client';
import type { DayCount, Doctor, Hold, PatientRecord, SlotItem, SlotPage, Specialty, VisitDetail } from '../api/types';
import { useAction } from '../api/useAction';
import { useMe } from '../auth/useMe';
import { DateField } from '../components/Calendar';
import { ErrorNote, Loading, PageHeader, Pick, TimePill, errorText } from '../components/ui';
import { dayLabel, timeIst, dayAt } from '../time/ist';
import { tokens } from '../theme';
import { BookPanel } from './admin/BookPanel';

/**
 * /find (F12, F13): one day of free times, grouped by doctor. The page opens on the first day that has a free time;
 * the pop-up calendar shows how many each day has. Choosing a time holds it and opens the confirmation on top.
 */
export function Find() {
  const [params, setParams] = useSearchParams();
  const specialtyId = params.get('specialtyId') ?? '';
  const doctorId = params.get('doctorId') ?? '';
  const moveFrom = params.get('moveFrom') ?? '';
  const caseId = params.get('caseId') ?? '';
  const givenPatient = params.get('patientId') ?? '';
  const { data: me } = useMe();
  const isAdmin = me?.role === 'ADMIN';
  const navigate = useNavigate();
  const [picked, setPicked] = useState<SlotItem | null>(null);
  const moveOrCase = !!moveFrom || !!caseId;
  const given = useQuery({ queryKey: ['record', givenPatient], queryFn: () => api<PatientRecord>(`/patients/${givenPatient}/record`), enabled: isAdmin && !!givenPatient });
  const patient = given.data?.patient;

  const filter = new URLSearchParams();
  if (specialtyId) filter.set('specialtyId', specialtyId);
  if (doctorId) filter.set('doctorId', doctorId);
  const specialties = useQuery({ queryKey: ['specialties'], queryFn: () => api<Specialty[]>('/specialties') });
  const doctors = useQuery({
    queryKey: ['doctors', specialtyId],
    queryFn: () => api<Doctor[]>('/doctors' + (specialtyId ? `?specialtyId=${specialtyId}` : '')),
  });
  const days = useQuery({
    queryKey: ['slots', 'days', { specialtyId, doctorId }],
    queryFn: () => api<DayCount[]>('/slots/days?' + filter.toString()),
  });
  const date = params.get('date') || days.data?.[0]?.date || '';
  const slots = useInfiniteQuery({
    queryKey: ['slots', { specialtyId, doctorId, date }],
    initialPageParam: '',
    enabled: !!date,
    queryFn: ({ pageParam }) => {
      const q = new URLSearchParams(filter);
      q.set('date', date);
      if (pageParam) q.set('cursor', pageParam);
      return api<SlotPage>('/slots?' + q.toString());
    },
    getNextPageParam: (last) => last.nextCursor ?? undefined,
  });
  const moving = useQuery({ queryKey: ['visit', moveFrom], queryFn: () => api<VisitDetail>(`/appointments/${moveFrom}`), enabled: !!moveFrom });

  const hold = useAction<Hold>({
    invalidate: [['slots']],
    onSuccess: (h) => navigate(`/find/hold/${h.holdId}?${params.toString()}`),
  });
  const pick = (slotId: string) => hold.mutate(
    { path: '/holds', json: { slotId, priorVisitId: moveFrom || undefined, caseId: caseId || undefined,
      patientId: isAdmin ? givenPatient : undefined } },
    { onError: () => { slots.refetch(); days.refetch(); } });

  const setFilter = (key: string, value: string) => {
    const next = new URLSearchParams(params);
    if (value) next.set(key, value);
    else next.delete(key);
    if (key === 'specialtyId') next.delete('doctorId');
    hold.reset();
    setParams(next, { replace: true });
  };

  const items = slots.data?.pages.flatMap((p) => p.items) ?? [];
  const byDoctor = new Map<string, SlotItem[]>();
  items.forEach((s) => byDoctor.set(s.doctorId, [...(byDoctor.get(s.doctorId) ?? []), s]));
  const doctorName = doctors.data?.find((d) => d.id === doctorId)?.displayName;
  const free = new Map(days.data?.map((d) => [d.date, d.free]));
  const nextDay = days.data?.find((d) => d.date > date)?.date;
  const none = (slots.isSuccess && items.length === 0) || (days.isSuccess && !date);
  const old = moving.data?.visit;
  const joinPath = `/waitlist/new?doctorId=${doctorId}${moveFrom ? `&originalVisitId=${moveFrom}` : ''}${isAdmin && givenPatient ? `&patientId=${givenPatient}` : ''}`;

  return (
    <>
      <PageHeader title={moveFrom ? (isAdmin ? 'Find a new time' : 'Move your visit') : isAdmin ? (patient ? `Book for ${patient.alias}` : 'Book for a patient') : 'Find a time'}
        intro={old && `${isAdmin ? `${old.patientAlias} was booked for` : 'Your visit on'} ${dayAt(old.startAt)}${isAdmin ? '. That visit' : ''} stays booked until you confirm the new one.`} />
      <Box component="section" role="search" aria-label="Filter times" sx={{ bgcolor: tokens.paper, borderRadius: { xs: '24px', sm: '32px' },
        px: { xs: 3, sm: 4 }, py: 1.75, display: 'grid', columnGap: 5, rowGap: 0.5, gridTemplateColumns: { sm: 'repeat(auto-fit, minmax(200px, 1fr))' } }}>
        {!moveFrom && <Pick bare label="Specialty" value={specialtyId} onChange={(v) => setFilter('specialtyId', v)}
          options={[['', 'Any specialty'], ...(specialties.data ?? []).filter((s) => s.active).map((s): [string, string] => [s.id, s.name])]} />}
        <Pick bare label="Doctor" value={doctorId} disabled={!!moveFrom} onChange={(v) => setFilter('doctorId', v)}
          options={[['', 'Any doctor'], ...(doctors.data ?? []).map((d): [string, string] => [d.id, d.displayName])]} />
        <DateField bare label="Day" value={date} free={days.data && free} onPick={(d) => setFilter('date', d)} />
      </Box>

      <Box aria-live="polite">
        {hold.isError && (
          <Alert severity="warning" sx={{ mt: 3.5 }} onClose={() => hold.reset()}>
            {hold.error instanceof ApiError && hold.error.code === 'SLOT_TAKEN'
              ? 'Someone else has just taken that time. The times below are up to date.'
              : isAdmin && hold.error instanceof ApiError && hold.error.code === 'LIVE_RESERVATION_EXISTS'
                ? 'This patient already has a time held or suggested. They need to answer it, or it has to run out, before you can hold another.'
                : errorText(hold.error, 'Could not hold that time.')}
          </Alert>
        )}
        <ErrorNote error={slots.error ?? days.error} onRetry={() => (days.isError ? days.refetch() : slots.refetch())} />
        {(slots.isLoading || days.isLoading) && <Loading label="Loading times" />}

        {items.length > 0 && (
          <Box component="section" sx={{ mt: 7 }}>
            <Typography variant="h2" sx={{ fontSize: 34 }}>{dayLabel(date)}</Typography>
            {[...byDoctor.values()].map((list) => (
              <Box key={list[0].doctorId} sx={{ display: 'flex', flexWrap: 'wrap', gap: '16px 48px', py: 4, borderBottom: `1px solid ${tokens.line}` }}>
                <Box sx={{ flex: '1 1 240px' }}>
                  <Typography variant="h3" sx={{ fontSize: 24 }}>{list[0].doctorName}</Typography>
                  <Typography color="textSecondary">{list[0].specialty}, {list[0].durationMinutes} minutes</Typography>
                </Box>
                <Box sx={{ display: 'flex', flexWrap: 'wrap', gap: 1.5, flex: '3 1 480px', minWidth: 0 }}>
                  {list.map((s) => (
                    <TimePill key={s.id} time={timeIst(s.startAt)} disabled={hold.isPending || (isAdmin && !!givenPatient && !patient)} onClick={() => (isAdmin && !moveOrCase ? setPicked(s) : pick(s.id))}
                      label={`${timeIst(s.startAt)} IST with ${s.doctorName}, ${s.durationMinutes} minutes, ${s.location}`} />
                  ))}
                </Box>
              </Box>
            ))}
            {slots.hasNextPage && (
              <Button variant="outlined" sx={{ mt: 4 }} onClick={() => slots.fetchNextPage()} disabled={slots.isFetchingNextPage}>Show more times</Button>
            )}
          </Box>
        )}

        {none && (
          <Box component="section" sx={{ mt: 7, maxWidth: 600 }}>
            <Typography variant="h2" sx={{ fontSize: 34 }}>
              No free times{date ? ` on ${dayLabel(date)}` : ''}{doctorName ? ` with ${doctorName}` : ''}
            </Typography>
            <Typography color="textSecondary" sx={{ mt: 1.5 }}>
              {nextDay ? 'Try another day' : 'Try another doctor'}, or join the waiting list{doctorName ? '' : ' of a doctor'}. When a time opens it
              is offered to one person at a time, in the order they joined.
            </Typography>
            <Stack direction="row" sx={{ mt: 3, gap: 1.5, flexWrap: 'wrap' }}>
              <Button variant="contained" component={RouterLink} to={joinPath}>
                {doctorName ? `Join the waiting list for ${doctorName}` : 'Join a waiting list'}
              </Button>
              {nextDay && <Button variant="outlined" onClick={() => setFilter('date', nextDay)}>See {dayLabel(nextDay)}</Button>}
            </Stack>
          </Box>
        )}
      </Box>
      <Outlet />
      {picked && <BookPanel key={picked.id} slotId={picked.id} startAt={picked.startAt} doctorName={picked.doctorName} patient={patient} onClose={() => setPicked(null)}
        onBooked={() => navigate(patient ? `/admin/patients/${patient.id}` : `/admin/board?date=${date}`)} />}
    </>
  );
}
