import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Alert, Box, Button, Stack, Table, TableBody, TableCell, TableHead, TableRow, Typography } from '@mui/material';
import { api } from '../../api/client';
import type { Absence, AbsencePreview, Doctor } from '../../api/types';
import { useAction } from '../../api/useAction';
import { useMe } from '../../auth/useMe';
import { DateField } from '../../components/Calendar';
import { say } from '../../components/toast';
import { ErrorNote, PageHeader, Pick, Row, Rows, SectionTabs, TableBox, TimePick, errorText } from '../../components/ui';
import { addDays, istDate, shortDay, shortWhen, timeIst, todayIst } from '../../time/ist';
import { ABSENCE_REASONS, reasonWord } from '../../words';
import { WeeklyHours } from '../../schedule/WeeklyHours';
import { SETTINGS_TABS } from '../admin/ClinicSetup';

const DAY_START = '00:00';
const DAY_END = '23:59';

/** "Mon 14 June to Tue 15 June", or with times when the period is only part of a day. */
function period(from: string, to: string): string {
  const [a, b] = [istDate(from), istDate(to)];
  const whole = timeIst(from) === DAY_START && [DAY_END, DAY_START].includes(timeIst(to));
  if (whole) {
    const last = timeIst(to) === DAY_START ? addDays(b, -1) : b;
    return a === last ? shortDay(a) : `${shortDay(a)} to ${shortDay(last)}`;
  }
  return a === b ? `${shortDay(a)}, ${timeIst(from)} to ${timeIst(to)}` : `${shortWhen(from)} to ${shortWhen(to)}`;
}

const plural = (n: number, one: string, many = one + 's') => `${n} ${n === 1 ? one : many}`;

/**
 * Time off (F34-F36): choose a period, see what it affects, then block it. Booked visits are never cancelled
 * silently; each becomes a visit for the hospital administrator to rebook. Doctors block their own time, the administrator any doctor's.
 */
export function BlockTime() {
  const { data: me } = useMe();
  const isAdmin = me?.role === 'ADMIN';
  const doctors = useQuery({ queryKey: ['doctors', ''], queryFn: () => api<Doctor[]>('/doctors'), enabled: isAdmin });
  const [chosen, setChosen] = useState('');
  const doctorId = isAdmin ? chosen || doctors.data?.[0]?.id || '' : me?.profile.doctorId ?? '';
  const today = todayIst();
  const [days, setDays] = useState({ from: today, to: today });
  const [fromTime, setFromTime] = useState(DAY_START);
  const [toTime, setToTime] = useState(DAY_END);
  const [reason, setReason] = useState('DOCTOR_LEAVE');
  const body = { doctorId, from: `${days.from}T${fromTime}:00+05:30`, to: `${days.to}T${toTime}:00+05:30`, reasonCode: reason };

  const absences = useQuery({ queryKey: ['absences', isAdmin ? '' : doctorId], enabled: isAdmin || !!doctorId,
    queryFn: () => api<Absence[]>(`/absences${isAdmin ? '' : `?doctorId=${doctorId}`}`) });
  const preview = useAction<AbsencePreview>();
  const create = useAction<{ casesCreated: number; blockedSlots: number }>({
    invalidate: [['absences'], ['cases'], ['board'], ['daySlots'], ['roster'], ['slots']],
    onSuccess: (r) => {
      preview.reset();
      say(r.casesCreated ? `Blocked. ${plural(r.casesCreated, 'visit is', 'visits are')} now with the front desk to rebook.` : 'Blocked.');
    },
  });
  const lift = useAction({ invalidate: [['absences'], ['board'], ['daySlots'], ['slots']], onSuccess: () => say('Lifted. Free times are back in search.') });
  const change = <T,>(set: (v: T) => void) => (v: T) => { set(v); preview.reset(); create.reset(); };
  const active = absences.data?.filter((a) => a.status === 'ACTIVE') ?? [];
  const p = preview.data;

  return (
    <>
      <PageHeader tight title={isAdmin ? 'Settings' : 'Time off'}
        intro={!isAdmin && 'Blocked times leave search at once. Booked visits are never cancelled silently: the front desk finds each patient a new time.'} />
      {isAdmin && <>
        <SectionTabs items={SETTINGS_TABS} />
        <Box component="section" sx={{ mb: 9 }}>
          <Typography variant="h2" sx={{ mb: 1.5 }}>Weekly hours</Typography>
          <Rows label="Weekly hours">{doctors.data?.filter((d) => d.active).map((d) => <Row key={d.id} sx={{ py: 1.75 }}><WeeklyHours doctorId={d.id} name={d.displayName} /></Row>)}</Rows>
        </Box>
      </>}
      <Box sx={{ display: 'grid', gridTemplateColumns: { xs: 'minmax(0, 1fr)', md: '1fr 1fr' }, gap: '56px 72px', mt: isAdmin ? 0 : 6 }}>
        <Box component="section">
          <Typography variant="h2">Block a period</Typography>
          <Stack sx={{ gap: 2.5, mt: 2.5 }}>
            {isAdmin && <Pick label="Doctor" value={doctorId} onChange={change(setChosen)} options={(doctors.data ?? []).map((d): [string, string] => [d.id, d.displayName])} />}
            <DateField range label="Days" value={days.from} to={days.to} min={today} onPick={(from, to) => change(setDays)({ from, to })} />
            <Box sx={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 3 }}>
              <TimePick label="From" value={fromTime} onChange={change(setFromTime)} extra={[[DAY_START, 'Start of day']]} />
              <TimePick label="Until" value={toTime} onChange={change(setToTime)} extra={[[DAY_END, 'End of day']]} />
            </Box>
            <Pick label="Reason" value={reason} onChange={change(setReason)} options={ABSENCE_REASONS.map((r): [string, string] => [r, reasonWord(r)])} />
            <Button variant="contained" sx={{ alignSelf: 'flex-start', mt: 1 }} disabled={!doctorId || preview.isPending}
              onClick={() => preview.mutate({ path: '/absences/preview', json: body })}>See what this affects</Button>
          </Stack>
        </Box>
        <Box component="section" aria-live="polite">
          <Typography variant="h2">What it affects</Typography>
          {preview.isError && <Alert severity="error" sx={{ mt: 2.5 }}>{errorText(preview.error)}</Alert>}
          {!p && !preview.isError && <Typography color="textSecondary" sx={{ mt: 2.5, maxWidth: '44ch' }}>Choose the days, then check. Nothing is blocked until you confirm.</Typography>}
          {p && (
            <>
              <Typography sx={{ mt: 2.5, mb: 2.5, fontSize: 18 }}>
                {p.visits.length ? `${plural(p.visits.length, 'booked visit needs', 'booked visits need')} a new time. ` : 'No booked visit is affected. '}
                {plural(p.freeSlots, 'free time closes', 'free times close')}
                {p.holds + p.offers > 0 && `, and ${plural(p.holds + p.offers, 'open offer or hold is', 'open offers or holds are')} withdrawn`}.
              </Typography>
              {p.visits.length > 0 && (
                <Rows label="Visits to rebook">
                  {p.visits.map((v) => (
                    <Row key={v.visitId} sx={{ py: 1.5 }}><Box component="span" sx={{ flex: 1 }}>{v.patientAlias}</Box><Box component="span" sx={{ color: 'text.secondary' }}>{shortWhen(v.startAt)}</Box></Row>
                  ))}
                </Rows>
              )}
              {p.activeSessions.length > 0 && (
                <Alert severity="warning" sx={{ mt: 2.5 }}>
                  {plural(p.activeSessions.length, 'patient is', 'patients are')} being seen in this period. Complete those visits first.
                </Alert>
              )}
              {create.isError && <Alert severity="error" sx={{ mt: 2.5 }}>{errorText(create.error)}</Alert>}
              <Button variant="contained" color="error" sx={{ mt: 3.5 }} disabled={p.activeSessions.length > 0 || create.isPending}
                onClick={() => create.mutate({ path: '/absences', json: body })}>{days.from === days.to ? 'Block this time' : 'Block these days'}</Button>
            </>
          )}
        </Box>
      </Box>

      <Box component="section" sx={{ mt: 10 }}>
        <Typography variant="h2" sx={{ mb: 3 }}>Blocked periods</Typography>
        <ErrorNote error={absences.error ?? lift.error} />
        {absences.data && active.length === 0 && <Typography color="textSecondary">Nothing is blocked.</Typography>}
        {active.length > 0 && (
          <TableBox>
            <Table>
              <TableHead><TableRow><TableCell>Period</TableCell><TableCell>Doctor</TableCell><TableCell>Reason</TableCell><TableCell>Visits to rebook</TableCell><TableCell><span /></TableCell></TableRow></TableHead>
              <TableBody>
                {active.map((a) => (
                  <TableRow key={a.id}>
                    <TableCell component="th" scope="row" sx={{ fontWeight: 500 }}>{period(a.from, a.to)}</TableCell>
                    <TableCell>{a.doctorName}</TableCell>
                    <TableCell>{reasonWord(a.reasonCode)}</TableCell>
                    <TableCell>{a.openCases + a.movedCases + a.closedCases === 0 ? 'None' : `${a.openCases} open, ${a.movedCases} moved, ${a.closedCases} closed`}</TableCell>
                    <TableCell>{a.openCases > 0 ? <Box component="span" sx={{ color: 'text.secondary' }}>Lift once every visit is settled</Box>
                      : <Button variant="text" disabled={lift.isPending} onClick={() => lift.mutate({ path: `/absences/${a.id}/lift` })}>Lift</Button>}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </TableBox>
        )}
      </Box>
    </>
  );
}
