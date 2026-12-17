import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import {
  Alert, Box, Button, MenuItem, Paper, Stack, Table, TableBody, TableCell, TableHead, TableRow, TextField, Typography,
} from '@mui/material';
import { api } from '../../api/client';
import type { Absence, AbsencePreview, Doctor } from '../../api/types';
import { useAction } from '../../api/useAction';
import { useMe } from '../../auth/useMe';
import { ConfirmDialog, ErrorNote, PageHeader, StatusChip, errorText, humanize } from '../../components/ui';
import { slotLabel, todayIst, whenIst } from '../../time/ist';

const REASONS = ['DOCTOR_LEAVE', 'DOCTOR_SICK', 'PROVIDER_CANCEL', 'CLINIC_CLOSURE'];

/**
 * Block time (F34-F36): preview first (free slots, holds, offers and the visits that become cases), then apply.
 * Doctors block their own time; reception can block any doctor's.
 */
export function BlockTime() {
  const { data: me } = useMe();
  const isAdmin = me?.role === 'ADMIN';
  const doctors = useQuery({ queryKey: ['doctors', ''], queryFn: () => api<Doctor[]>('/doctors'), enabled: isAdmin });
  const [chosen, setChosen] = useState('');
  const doctorId = isAdmin ? chosen || doctors.data?.[0]?.id || '' : me?.profile.doctorId ?? '';
  const [fromDate, setFromDate] = useState(todayIst());
  const [fromTime, setFromTime] = useState('00:00');
  const [toDate, setToDate] = useState(todayIst());
  const [toTime, setToTime] = useState('23:59');
  const [reason, setReason] = useState('DOCTOR_LEAVE');
  const [confirmOpen, setConfirmOpen] = useState(false);
  const body = { doctorId, from: `${fromDate}T${fromTime}:00+05:30`, to: `${toDate}T${toTime}:00+05:30`, reasonCode: reason };

  const absences = useQuery({
    queryKey: ['absences', doctorId],
    queryFn: () => api<Absence[]>(`/absences${doctorId ? `?doctorId=${doctorId}` : ''}`),
    enabled: !!doctorId,
  });
  const preview = useAction<AbsencePreview>();
  const create = useAction<{ casesCreated: number; blockedSlots: number }>({
    invalidate: [['absences'], ['cases'], ['board'], ['daySlots']],
    onSuccess: () => { setConfirmOpen(false); preview.reset(); },
  });
  const lift = useAction({ invalidate: [['absences'], ['board'], ['daySlots']] });

  return (
    <>
      <PageHeader title="Block time"
        intro="Blocked times disappear from search at once. Booked visits in the period become cases for reception to rebook; they are never silently cancelled." />
      <Paper sx={{ p: 3, display: 'grid', gap: 2, maxWidth: 860 }}>
        {isAdmin && (
          <TextField select label="Doctor" value={doctorId} onChange={(e) => setChosen(e.target.value)} sx={{ maxWidth: 320 }}>
            {doctors.data?.map((d) => <MenuItem key={d.id} value={d.id}>{d.displayName}</MenuItem>) ?? []}
          </TextField>
        )}
        <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap' }}>
          <TextField type="date" label="From day" value={fromDate} onChange={(e) => setFromDate(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField type="time" label="From time (IST)" value={fromTime} onChange={(e) => setFromTime(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField type="date" label="To day" value={toDate} onChange={(e) => setToDate(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField type="time" label="To time (IST)" value={toTime} onChange={(e) => setToTime(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField select label="Reason" value={reason} onChange={(e) => setReason(e.target.value)} sx={{ minWidth: 200 }}>
            {REASONS.map((r) => <MenuItem key={r} value={r}>{humanize(r)}</MenuItem>)}
          </TextField>
        </Stack>
        <Box>
          <Button variant="outlined" disabled={!doctorId || preview.isPending}
            onClick={() => preview.mutate({ path: '/absences/preview', json: body })}>Preview impact</Button>
        </Box>
        {preview.isError && <Alert severity="error">{errorText(preview.error)}</Alert>}
        {preview.data && (
          <Box>
            <Typography sx={{ fontWeight: 700 }}>
              {preview.data.freeSlots} free times will be blocked · {preview.data.holds} holds and {preview.data.offers} offers withdrawn ·{' '}
              {preview.data.visits.length} booked visits become cases
            </Typography>
            {preview.data.activeSessions.length > 0 && (
              <Alert severity="warning" sx={{ mt: 1 }}>
                {preview.data.activeSessions.length} patient(s) are checked in or being seen in this period. Finish those visits first.
              </Alert>
            )}
            {preview.data.visits.length > 0 && (
              <Table size="small" sx={{ mt: 1 }}>
                <TableHead><TableRow><TableCell>Patient</TableCell><TableCell>Time</TableCell><TableCell>Reference</TableCell></TableRow></TableHead>
                <TableBody>
                  {preview.data.visits.map((v) => (
                    <TableRow key={v.visitId}><TableCell>{v.patientAlias}</TableCell>
                      <TableCell>{slotLabel(v.startAt, v.endAt)}</TableCell><TableCell>{v.referenceCode}</TableCell></TableRow>
                  ))}
                </TableBody>
              </Table>
            )}
            <Button sx={{ mt: 2 }} variant="contained" color="error" disabled={preview.data.activeSessions.length > 0}
              onClick={() => setConfirmOpen(true)}>Block this time</Button>
          </Box>
        )}
        {create.isSuccess && (
          <Alert severity="success">Blocked {create.data.blockedSlots} times; {create.data.casesCreated} cases opened.</Alert>
        )}
      </Paper>

      <Typography variant="h2" sx={{ mt: 4, mb: 1.5 }}>Blocked periods</Typography>
      <ErrorNote error={absences.error ?? lift.error} />
      <Paper>
        <Table>
          <TableHead><TableRow><TableCell>Doctor</TableCell><TableCell>Period</TableCell><TableCell>Reason</TableCell>
            <TableCell>Cases (open/moved/closed)</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
          <TableBody>
            {absences.data?.map((a) => (
              <TableRow key={a.id}>
                <TableCell>{a.doctorName}</TableCell>
                <TableCell>{whenIst(a.from)} to {whenIst(a.to)}</TableCell>
                <TableCell>{humanize(a.reasonCode)}</TableCell>
                <TableCell>{a.openCases} / {a.movedCases} / {a.closedCases}</TableCell>
                <TableCell><StatusChip status={a.status} /></TableCell>
                <TableCell>
                  {a.status === 'ACTIVE' && (
                    <Button size="small" disabled={a.openCases > 0} title={a.openCases > 0 ? 'Resolve open cases first' : ''}
                      onClick={() => lift.mutate({ path: `/absences/${a.id}/lift` })}>Lift</Button>
                  )}
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </Paper>

      <ConfirmDialog open={confirmOpen} title="Block this time?" confirmLabel="Block time" danger busy={create.isPending}
        onClose={() => setConfirmOpen(false)} onConfirm={() => create.mutate({ path: '/absences', json: body })}>
        <Typography>Search stops showing these times immediately, and affected patients are told their visit needs a new time.</Typography>
        {create.isError && <Alert severity="error" sx={{ mt: 1 }}>{errorText(create.error)}</Alert>}
      </ConfirmDialog>
    </>
  );
}
