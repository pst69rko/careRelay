import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Alert, Box, Button, MenuItem, Paper, Stack, TextField, Typography } from '@mui/material';
import { api } from '../../api/client';
import type { Doctor, SlotPage, WalkIn } from '../../api/types';
import { useAction } from '../../api/useAction';
import { Empty, ErrorNote, Loading, PageHeader, StatusChip, errorText } from '../../components/ui';
import { rangeIst, timeIst, todayIst, whenIst } from '../../time/ist';

/** /admin/walkins (F44, P1): arrivals without a booking queue here; serving one uses a normal hold + confirm. */
export function WalkIns() {
  const queue = useQuery({ queryKey: ['walkins'], queryFn: () => api<{ items: WalkIn[] }>('/admin/walkins') });
  const doctors = useQuery({ queryKey: ['doctors', ''], queryFn: () => api<Doctor[]>('/doctors') });
  const today = useQuery({ queryKey: ['slots', 'today'], queryFn: () => api<SlotPage>(`/slots?date=${todayIst()}`) });
  const [alias, setAlias] = useState('');
  const [doctorId, setDoctorId] = useState('');
  const [slotFor, setSlotFor] = useState<Record<string, string>>({});
  const add = useAction({ invalidate: [['walkins']], onSuccess: () => setAlias('') });
  const assign = useAction({ invalidate: [['walkins'], ['slots'], ['board']] });
  const leave = useAction({ invalidate: [['walkins']] });

  return (
    <>
      <PageHeader title="Walk-ins" intro="Patients who arrive without a booking. Assign one to a free time today; if someone else holds that time, the walk-in stays in the queue." />
      <Paper component="form" sx={{ p: 2.5, mb: 3, display: 'flex', gap: 2, flexWrap: 'wrap', alignItems: 'center' }}
        onSubmit={(e) => { e.preventDefault(); add.mutate({ path: '/admin/walkins', json: { alias, doctorId: doctorId || undefined } }); }}>
        <TextField size="small" label="Patient alias" required value={alias} onChange={(e) => setAlias(e.target.value)} />
        <TextField select size="small" label="Preferred doctor" value={doctorId} onChange={(e) => setDoctorId(e.target.value)} sx={{ minWidth: 200 }}>
          <MenuItem value="">Any</MenuItem>
          {doctors.data?.map((d) => <MenuItem key={d.id} value={d.id}>{d.displayName}</MenuItem>) ?? []}
        </TextField>
        <Button type="submit" variant="contained" disabled={add.isPending}>Add to queue</Button>
        {add.isError && <Alert severity="error">{errorText(add.error)}</Alert>}
      </Paper>
      {queue.isLoading && <Loading />}
      <ErrorNote error={queue.error ?? leave.error} />
      {assign.isError && <Alert severity="warning" sx={{ mb: 2 }}>{errorText(assign.error)} The walk-in stays in the queue.</Alert>}
      {queue.data?.items.length === 0 && <Empty title="Nobody is waiting" />}
      <Stack sx={{ gap: 1.5 }}>
        {queue.data?.items.map((w) => {
          const options = (today.data?.items ?? []).filter((s) => !w.doctorId || s.doctorId === w.doctorId);
          return (
            <Paper key={w.id} sx={{ p: 2.5 }}>
              <Stack direction="row" sx={{ justifyContent: 'space-between', flexWrap: 'wrap', gap: 2 }}>
                <Box>
                  <Typography sx={{ fontWeight: 800 }}>#{w.position} · {w.patientAlias}</Typography>
                  <Typography variant="body2" color="text.secondary">
                    Arrived {whenIst(w.arrivedAt)}{w.doctorName && ` · prefers ${w.doctorName}`}
                    {w.assignedStartAt && ` · assigned ${timeIst(w.assignedStartAt)} IST`}
                  </Typography>
                </Box>
                <StatusChip status={w.status} />
              </Stack>
              {w.status === 'WAITING' && (
                <Stack direction="row" sx={{ mt: 2, gap: 1, flexWrap: 'wrap', alignItems: 'center' }}>
                  <TextField select size="small" label="Free time today" value={slotFor[w.id] ?? ''} sx={{ minWidth: 260 }}
                    onChange={(e) => setSlotFor({ ...slotFor, [w.id]: e.target.value })}>
                    {options.length === 0 && <MenuItem value="" disabled>No free times left today</MenuItem>}
                    {options.map((s) => <MenuItem key={s.id} value={s.id}>{rangeIst(s.startAt, s.endAt)} · {s.doctorName}</MenuItem>)}
                  </TextField>
                  <Button variant="contained" disabled={!slotFor[w.id] || assign.isPending}
                    onClick={() => assign.mutate({ path: `/admin/walkins/${w.id}/assign`, json: { slotId: slotFor[w.id] } })}>Assign</Button>
                  <Button onClick={() => leave.mutate({ path: `/admin/walkins/${w.id}/leave` })}>Left</Button>
                </Stack>
              )}
            </Paper>
          );
        })}
      </Stack>
    </>
  );
}
