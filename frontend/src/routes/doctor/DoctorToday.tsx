import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Box, Button, Paper, Stack, TextField, Typography } from '@mui/material';
import { api } from '../../api/client';
import type { Roster } from '../../api/types';
import { useAction } from '../../api/useAction';
import { Empty, ErrorNote, Loading, PageHeader, StatusChip, errorText } from '../../components/ui';
import { dayLabel, rangeIst, todayIst } from '../../time/ist';
import { tokens } from '../../theme';

/** /doctor/today (F31-F33): the doctor's day. Reception checks patients in; the doctor starts and completes. */
export function DoctorToday() {
  const [date, setDate] = useState(todayIst());
  const roster = useQuery({ queryKey: ['roster', date], queryFn: () => api<Roster>(`/roster?date=${date}`) });
  const move = useAction({ invalidate: [['roster']] });
  return (
    <>
      <PageHeader title="Today" intro="Patients appear as checked in when reception marks their arrival."
        actions={<TextField type="date" size="small" label="Day" value={date} onChange={(e) => setDate(e.target.value)}
          slotProps={{ inputLabel: { shrink: true } }} />} />
      {roster.isLoading && <Loading />}
      <ErrorNote error={roster.error} onRetry={() => roster.refetch()} />
      {move.isError && <ErrorNote error={move.error} />}
      {roster.data && (
        <Typography variant="h2" sx={{ mb: 1.5 }}>{roster.data.doctorName} · {dayLabel(date)}</Typography>
      )}
      {roster.data?.items.length === 0 && <Empty title="No visits booked for this day" />}
      <Stack sx={{ gap: 1 }}>
        {roster.data?.items.map((r) => (
          <Paper key={r.appointmentId} sx={{ p: 2, display: 'flex', gap: 2, alignItems: 'center', flexWrap: 'wrap',
            borderLeft: `4px solid ${r.flags.includes('NEXT') ? tokens.hot : tokens.line}` }}>
            <Typography sx={{ fontWeight: 800, fontSize: 20, color: tokens.brand, minWidth: 170 }}>
              {rangeIst(r.startAt, r.endAt)}
            </Typography>
            <Box sx={{ flex: 1 }}>
              <Typography sx={{ fontWeight: 700 }}>{r.patientAlias}</Typography>
              {r.flags.includes('NEXT') && <Typography variant="body2" color="secondary">Next</Typography>}
            </Box>
            <StatusChip status={r.status} />
            {r.status === 'CHECKED_IN' && (
              <Button variant="contained" onClick={() => move.mutate({ path: `/appointments/${r.appointmentId}/transition`,
                json: { targetState: 'IN_PROGRESS', version: r.version } })}>Start visit</Button>
            )}
            {r.status === 'IN_PROGRESS' && (
              <Button variant="contained" onClick={() => move.mutate({ path: `/appointments/${r.appointmentId}/transition`,
                json: { targetState: 'COMPLETED', version: r.version } })}>Complete</Button>
            )}
          </Paper>
        ))}
      </Stack>
      {move.isError && <Typography color="error">{errorText(move.error)}</Typography>}
    </>
  );
}
