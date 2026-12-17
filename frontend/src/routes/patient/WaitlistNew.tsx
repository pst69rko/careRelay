import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useNavigate, useSearchParams } from 'react-router';
import {
  Alert, Box, Button, IconButton, MenuItem, Paper, Stack, TextField, ToggleButton, ToggleButtonGroup, Typography,
} from '@mui/material';
import { api } from '../../api/client';
import type { Doctor, WaitEntry } from '../../api/types';
import { useAction } from '../../api/useAction';
import { useMe } from '../../auth/useMe';
import { PatientPicker } from '../../components/PatientPicker';
import { PageHeader, errorText } from '../../components/ui';
import { WEEKDAYS, nextIstDates } from '../../time/ist';
import type { PatientSummary } from '../../api/types';

/** /waitlist/new (F24): every entry names a doctor (decision D4); EARLIER entries come from a booked visit. */
export function WaitlistNew() {
  const [params] = useSearchParams();
  const navigate = useNavigate();
  const { data: me } = useMe();
  const originalVisitId = params.get('originalVisitId') ?? '';
  const doctors = useQuery({ queryKey: ['doctors', ''], queryFn: () => api<Doctor[]>('/doctors') });
  const dates = nextIstDates(29);
  const [doctorId, setDoctorId] = useState(params.get('doctorId') ?? '');
  const [from, setFrom] = useState(dates[0]);
  const [to, setTo] = useState(dates[14]);
  const [notice, setNotice] = useState(60);
  const [channel, setChannel] = useState<'INBOX' | 'CALL'>('INBOX');
  const [windows, setWindows] = useState<{ weekday: number; from: string; to: string }[]>([]);
  const [patient, setPatient] = useState<PatientSummary | null>(null);
  const join = useAction<WaitEntry>({ invalidate: [['waitlist'], ['visits']], onSuccess: () => navigate(me?.role === 'ADMIN' ? '/admin/board' : '/waitlist') });

  return (
    <>
      <PageHeader title={originalVisitId ? 'Ask for an earlier time' : 'Join a waiting list'}
        intro={originalVisitId ? 'You keep your current visit. If an earlier time of the same length opens with the same doctor, we offer it to you first-come, first-served.'
          : 'Tell us which doctor and which days work. Offers are exclusive to you for a few minutes.'} />
      <Paper component="form" sx={{ p: 3, maxWidth: 760, display: 'grid', gap: 2.5 }}
        onSubmit={(e) => {
          e.preventDefault();
          join.mutate({ path: '/waitlist', json: {
            doctorId: doctorId || undefined, dateRange: { from, to }, noticeMinutes: notice, channel,
            localWindows: windows, originalVisitId: originalVisitId || undefined,
            patientId: me?.role === 'ADMIN' ? patient?.id : undefined } });
        }}>
        {me?.role === 'ADMIN' && <PatientPicker value={patient} onChange={setPatient} />}
        <TextField select label="Doctor" required value={doctorId} disabled={!!originalVisitId}
          onChange={(e) => setDoctorId(e.target.value)}>
          {doctors.data?.map((d) => <MenuItem key={d.id} value={d.id}>{d.displayName} · {d.specialty}</MenuItem>) ?? []}
        </TextField>
        <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap' }}>
          <TextField type="date" label="From" value={from} onChange={(e) => setFrom(e.target.value)}
            slotProps={{ inputLabel: { shrink: true } }} />
          <TextField type="date" label="To" value={to} onChange={(e) => setTo(e.target.value)}
            slotProps={{ inputLabel: { shrink: true } }} />
          <TextField type="number" label="Notice I need (minutes)" value={notice}
            onChange={(e) => setNotice(Number(e.target.value))} sx={{ width: 220 }}
            helperText="How long before the visit you must know." />
        </Stack>
        <Box>
          <Typography sx={{ fontWeight: 700, mb: 1 }}>How should we reach you?</Typography>
          <ToggleButtonGroup exclusive value={channel} onChange={(_, v) => v && setChannel(v)}>
            <ToggleButton value="INBOX">Inbox message</ToggleButton>
            <ToggleButton value="CALL">Phone call from reception</ToggleButton>
          </ToggleButtonGroup>
        </Box>
        <Box>
          <Typography sx={{ fontWeight: 700 }}>Times that suit me (optional)</Typography>
          <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>No rows means any time in the date range.</Typography>
          {windows.map((w, i) => (
            <Stack key={i} direction="row" sx={{ gap: 1, mb: 1, alignItems: 'center' }}>
              <TextField select size="small" label="Day" value={w.weekday} sx={{ width: 150 }}
                onChange={(e) => setWindows(windows.map((x, j) => j === i ? { ...x, weekday: Number(e.target.value) } : x))}>
                {WEEKDAYS.slice(1).map((d, k) => <MenuItem key={d} value={k + 1}>{d}</MenuItem>)}
              </TextField>
              <TextField size="small" type="time" label="From" value={w.from} slotProps={{ inputLabel: { shrink: true } }}
                onChange={(e) => setWindows(windows.map((x, j) => j === i ? { ...x, from: e.target.value } : x))} />
              <TextField size="small" type="time" label="To" value={w.to} slotProps={{ inputLabel: { shrink: true } }}
                onChange={(e) => setWindows(windows.map((x, j) => j === i ? { ...x, to: e.target.value } : x))} />
              <IconButton aria-label="Remove" onClick={() => setWindows(windows.filter((_, j) => j !== i))}>×</IconButton>
            </Stack>
          ))}
          <Button size="small" onClick={() => setWindows([...windows, { weekday: 1, from: '09:00', to: '12:00' }])}>
            Add a time window
          </Button>
        </Box>
        {join.isError && <Alert severity="error">{errorText(join.error)}</Alert>}
        <Box><Button type="submit" variant="contained" size="large" disabled={join.isPending}>Join</Button></Box>
      </Paper>
    </>
  );
}
