import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Box, ButtonBase, Typography } from '@mui/material';
import { api } from '../api/client';
import type { DaySlots, Roster } from '../api/types';
import { useMe } from '../auth/useMe';
import { Calendar, DateField } from '../components/Calendar';
import { ErrorNote, Loading, PageHeader, Row, Rows, Status, display } from '../components/ui';
import { WeeklyHours } from '../schedule/WeeklyHours';
import { dayLabel, serverNow, timeIst, todayIst } from '../time/ist';
import { tokens } from '../theme';
import { visitWord } from '../words';
import { PatientHistory } from './doctor/PatientHistory';

/**
 * /doctor/schedule: one day at a time. The day's appointments are on the left, and a calendar that is always open is on
 * the right (on a phone, a date field above the list).
 */
export function DoctorSchedule() {
  const { data: me } = useMe();
  const doctorId = me?.profile.doctorId ?? '';
  const [day, setDay] = useState(todayIst());
  const [open, setOpen] = useState<Roster['items'][number] | null>(null);
  const roster = useQuery({ queryKey: ['roster', day], queryFn: () => api<Roster>(`/roster?date=${day}`), enabled: !!doctorId });
  const slots = useQuery({ queryKey: ['daySlots', doctorId, day], queryFn: () => api<DaySlots>(`/doctors/${doctorId}/slots?date=${day}`), enabled: !!doctorId });

  const visits = roster.data?.items ?? [];
  const times = slots.data?.items ?? [];
  const free = times.filter((s) => s.status === 'AVAILABLE' && new Date(s.startAt) > serverNow());
  const off = times.filter((s) => s.status === 'BLOCKED');
  const summary = [
    visits.length > 0 && `${visits.length} ${visits.length === 1 ? 'visit' : 'visits'}.`,
    off.length > 0 && (off.length === times.length ? 'Time off all day.' : `Time off from ${timeIst(off[0].startAt)} to ${timeIst(off.at(-1)!.endAt)}.`),
    times.length === 0 && visits.length === 0 && 'No hours on this day.',
  ].filter(Boolean).join(' ') || 'No visits.';
  const error = roster.error ?? slots.error;

  return (
    <>
      <PageHeader tight title="My schedule" />
      <Box sx={{ display: 'grid', gridTemplateColumns: { xs: 'minmax(0, 1fr)', md: 'minmax(0, 1fr) 378px' }, gap: { xs: 6, md: 8, lg: 11 }, alignItems: 'start' }}>
        <Box component="section" aria-live="polite">
          <Box sx={{ display: { md: 'none' }, mb: 3.5 }}><DateField label="Day" value={day} onPick={setDay} /></Box>
          <Typography variant="h2" sx={{ fontSize: 34 }}>{day === todayIst() && 'Today, '}{dayLabel(day)}</Typography>
          <ErrorNote error={error} onRetry={() => { roster.refetch(); slots.refetch(); }} />
          {!(roster.data && slots.data) && !error && <Loading label="Loading the day" />}
          {roster.data && slots.data && (
            <>
              <Typography color="textSecondary" sx={{ mt: 1, mb: 3 }}>{summary}</Typography>
              {visits.length > 0 && (
                <Rows label="Appointments">
                  {visits.map((r) => (
                    <Row key={r.appointmentId} sx={{ p: 0 }}>
                      <ButtonBase onClick={() => setOpen(r)} sx={{ width: '100%', minHeight: 64, display: 'flex', gap: 2.5, justifyContent: 'flex-start', textAlign: 'left',
                        opacity: r.status === 'COMPLETED' ? 0.75 : 1, '&:hover .t': { textDecoration: 'underline', textUnderlineOffset: 5, textDecorationThickness: 1 },
                        '&:focus-visible': { outline: `2px solid ${tokens.rose}`, outlineOffset: 3 } }}>
                        <Box component="span" sx={{ ...display, fontSize: 24, width: 84, flex: 'none' }}>{timeIst(r.startAt)}</Box>
                        <Box component="span" className="t" sx={{ flex: 1, fontSize: 18 }}>{r.patientAlias}</Box>
                        <Status word={visitWord(r.status)} />
                      </ButtonBase>
                    </Row>
                  ))}
                </Rows>
              )}
              {free.length > 0 && <Typography color="textSecondary" sx={{ mt: 3.5 }}>Still free: {free.map((s) => timeIst(s.startAt)).join(', ')}</Typography>}
            </>
          )}
        </Box>
        <Box component="aside">
          <Box sx={{ display: { xs: 'none', md: 'block' }, bgcolor: tokens.paper, borderRadius: '28px', mb: 4 }}><Calendar value={day} onPick={setDay} /></Box>
          <Box sx={{ px: { md: 3.5 } }}><WeeklyHours doctorId={doctorId} /></Box>
        </Box>
      </Box>
      {open && <PatientHistory patientId={open.patientId} name={open.patientAlias} onClose={() => setOpen(null)} />}
    </>
  );
}
