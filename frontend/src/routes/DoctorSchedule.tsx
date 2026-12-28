import { useState } from 'react';
import { Link as RouterLink } from 'react-router';
import { useQuery } from '@tanstack/react-query';
import { Box, Button, ButtonBase, Typography } from '@mui/material';
import { api } from '../api/client';
import type { Board, BoardItem, DaySlots, Doctor, Roster, Schedule } from '../api/types';
import { useMe } from '../auth/useMe';
import { Calendar, DateField } from '../components/Calendar';
import { ErrorNote, Facts, Loading, PageHeader, Pick, Row, Rows, SectionTabs, SidePanel, Status, display } from '../components/ui';
import { HoursEditor } from '../schedule/HoursEditor';
import { describeWeek, weekOn } from '../schedule/hours';
import { dayLabel, serverNow, shortDay, timeIst, todayIst, whenIst } from '../time/ist';
import { tokens } from '../theme';
import { describeSlot } from '../words';

export const SCHEDULE_TABS = [{ to: '/admin/schedules', label: 'Visits' }, { to: '/admin/absences', label: 'Time off' }];

/** The doctor's own API gives visits and times apart; put them together the way the front desk board has them. */
function joinDay(roster: Roster, slots: DaySlots): BoardItem[] {
  const byStart = new Map(slots.items.map((s): [string, BoardItem] => [s.startAt, { slotId: s.id, startAt: s.startAt, endAt: s.endAt, slotStatus: s.status,
    visit: null, reservation: null, vacancy: null, flags: [] }]));
  for (const r of roster.items) {
    const slot = byStart.get(r.startAt);
    byStart.set(r.startAt, { slotId: slot?.slotId ?? r.appointmentId, startAt: r.startAt, endAt: r.endAt, slotStatus: slot?.slotStatus ?? 'BOOKED', reservation: null,
      vacancy: null, flags: r.flags, visit: { id: r.appointmentId, patientAlias: r.patientAlias, patientId: '', status: r.status, version: r.version, referenceCode: '', bookingChannel: '' } });
  }
  return [...byStart.values()].sort((a, b) => a.startAt.localeCompare(b.startAt));
}

/**
 * /doctor/schedule and /admin/schedules: one day at a time. The day's appointments are on the left, and a calendar
 * that is always open is on the right (on a phone, a date field above the list).
 */
export function DoctorSchedule() {
  const { data: me } = useMe();
  const isAdmin = me?.role === 'ADMIN';
  const doctors = useQuery({ queryKey: ['doctors', ''], queryFn: () => api<Doctor[]>('/doctors'), enabled: isAdmin });
  const [chosen, setChosen] = useState('');
  const doctorId = isAdmin ? chosen || doctors.data?.[0]?.id || '' : me?.profile.doctorId ?? '';
  const doctorName = isAdmin ? doctors.data?.find((d) => d.id === doctorId)?.displayName : me?.profile.displayName;
  const [day, setDay] = useState(todayIst());
  const [picked, setPicked] = useState<BoardItem | null>(null);
  const [editing, setEditing] = useState(false);

  const schedule = useQuery({ queryKey: ['schedule', doctorId], queryFn: () => api<Schedule>(`/doctors/${doctorId}/schedule`), enabled: !!doctorId });
  const board = useQuery({
    queryKey: ['board', day, doctorId],
    queryFn: () => api<Board>(`/admin/board?date=${day}&doctorId=${doctorId}`),
    enabled: isAdmin && !!doctorId,
  });
  const roster = useQuery({ queryKey: ['roster', day], queryFn: () => api<Roster>(`/roster?date=${day}`), enabled: !isAdmin && !!doctorId });
  const slots = useQuery({
    queryKey: ['daySlots', doctorId, day],
    queryFn: () => api<DaySlots>(`/doctors/${doctorId}/slots?date=${day}`),
    enabled: !isAdmin && !!doctorId,
  });

  const items = isAdmin ? board.data?.doctors[0]?.items : roster.data && slots.data && joinDay(roster.data, slots.data);
  const error = board.error ?? roster.error ?? slots.error;
  const seen = (items ?? []).map((it) => ({ it, w: describeSlot(it, timeIst) }));
  const rows = seen.filter(({ w }) => w.who);
  const visits = seen.filter(({ it }) => it.visit).length;
  const free = seen.filter(({ it }) => it.slotStatus === 'AVAILABLE' && !it.visit && new Date(it.startAt) > serverNow());
  const blocked = seen.filter(({ it }) => it.slotStatus === 'BLOCKED');
  const summary = [
    visits > 0 && `${visits} ${visits === 1 ? 'visit' : 'visits'}.`,
    blocked.length > 0 && (blocked.length === seen.length ? 'Time off all day.' : `Blocked from ${timeIst(blocked[0].it.startAt)} to ${timeIst(blocked.at(-1)!.it.endAt)}.`),
    items?.length === 0 && 'No hours on this day.',
  ].filter(Boolean).join(' ') || 'No visits.';
  const hours = schedule.data && describeWeek(weekOn(schedule.data.rules, todayIst()));
  // Hours published for a later day are named here, so publishing has a visible result before they start.
  const nextStart = schedule.data?.rules.map((r) => r.effectiveFrom).filter((d) => d > todayIst()).sort()[0];
  const nextHours = nextStart && describeWeek(weekOn(schedule.data!.rules, nextStart));
  const pickDay = (d: string) => { setDay(d); setPicked(null); };
  const p = picked && describeSlot(picked, timeIst);

  return (
    <>
      <PageHeader tight title={isAdmin ? 'Schedules' : 'My schedule'} actions={isAdmin && (
        <Box sx={{ width: 240 }}>
          <Pick label="Doctor" value={doctorId} onChange={setChosen} options={(doctors.data ?? []).map((d): [string, string] => [d.id, d.displayName])} />
        </Box>
      )} />
      {isAdmin && <SectionTabs items={SCHEDULE_TABS} />}
      <Box sx={{ display: 'grid', gridTemplateColumns: { xs: 'minmax(0, 1fr)', md: 'minmax(0, 1fr) 378px' }, gap: { xs: 6, md: 8, lg: 11 }, alignItems: 'start' }}>
        <Box component="section" aria-live="polite">
          <Box sx={{ display: { md: 'none' }, mb: 3.5 }}><DateField label="Day" value={day} onPick={pickDay} /></Box>
          <Typography variant="h2" sx={{ fontSize: 34 }}>{day === todayIst() && 'Today, '}{dayLabel(day)}</Typography>
          <ErrorNote error={error} onRetry={() => { board.refetch(); roster.refetch(); slots.refetch(); }} />
          {!items && !error && <Loading label="Loading the day" />}
          {items && (
            <>
              <Typography color="textSecondary" sx={{ mt: 1, mb: 3 }}>{summary}</Typography>
              {rows.length > 0 && (
                <Rows label="Appointments">
                  {rows.map(({ it, w }) => (
                    <Row key={it.slotId} sx={{ p: 0 }}>
                      <ButtonBase onClick={() => setPicked(it)} sx={{ width: '100%', minHeight: 64, display: 'flex', gap: 2.5, justifyContent: 'flex-start', textAlign: 'left',
                        opacity: w.look === 'done' ? 0.7 : 1, '&:hover .t': { textDecoration: 'underline', textUnderlineOffset: 5, textDecorationThickness: 1 },
                        '&:focus-visible': { outline: `2px solid ${tokens.rose}`, outlineOffset: 3 } }}>
                        <Box component="span" sx={{ ...display, fontSize: 24, width: 84, flex: 'none' }}>{timeIst(it.startAt)}</Box>
                        <Box component="span" className="t" sx={{ flex: 1, fontSize: 18 }}>{w.who}</Box>
                        {w.state !== 'Booked' && <Status word={[w.state, w.tone]} wrap />}
                      </ButtonBase>
                    </Row>
                  ))}
                </Rows>
              )}
              {free.length > 0 && <Typography color="textSecondary" sx={{ mt: 3.5 }}>Still free: {free.map(({ it }) => timeIst(it.startAt)).join(', ')}</Typography>}
            </>
          )}
        </Box>
        <Box component="aside">
          <Box sx={{ display: { xs: 'none', md: 'block' }, bgcolor: tokens.paper, borderRadius: '28px', mb: 4 }}><Calendar value={day} onPick={pickDay} /></Box>
          <Box sx={{ px: { md: 3.5 } }}>
            <Typography variant="h3" component="h2">Weekly hours</Typography>
            <ErrorNote error={schedule.error} />
            {hours?.length === 0 && <Typography color="textSecondary" sx={{ mt: 0.75 }}>No hours published yet.</Typography>}
            {hours?.map(([days, text]) => <Typography key={days} color="textSecondary" sx={{ mt: 0.75 }}>{days}, {text}.</Typography>)}
            {nextHours && (
              <Box sx={{ mt: 1.5 }}>
                <Typography sx={{ fontWeight: 500 }}>From {shortDay(nextStart)}</Typography>
                {nextHours.length === 0 && <Typography color="textSecondary">Closed.</Typography>}
                {nextHours.map(([days, text]) => <Typography key={days} color="textSecondary">{days}, {text}.</Typography>)}
              </Box>
            )}
            {schedule.data && <Button variant="text" sx={{ mt: 0.5 }} onClick={() => setEditing(true)}>Edit hours</Button>}
          </Box>
        </Box>
      </Box>

      {picked && p && (
        <SidePanel title={p.who} onClose={() => setPicked(null)}>
          <Facts rows={[
            ['When', whenIst(picked.startAt)],
            ['Until', timeIst(picked.endAt)],
            ['Doctor', doctorName ?? ''],
            ['Status', <Status key="s" word={[p.state, p.tone]} />],
            ...(picked.visit?.referenceCode ? [['Reference', picked.visit.referenceCode] as [string, string]] : []),
            ...(picked.reservation ? [['Held until', timeIst(picked.reservation.expiresAt)] as [string, string]] : []),
          ]} />
          {isAdmin && picked.visit && <Button variant="outlined" component={RouterLink} to={`/visits/${picked.visit.id}?date=${day}`}>Open visit</Button>}
          {isAdmin && picked.vacancy && picked.slotStatus === 'REVIEW' && <Button variant="outlined" component={RouterLink} to="/admin/vacancies">Decide on this time</Button>}
        </SidePanel>
      )}
      {editing && schedule.data && <HoursEditor schedule={schedule.data} onClose={() => setEditing(false)} />}
    </>
  );
}
