import { useQuery } from '@tanstack/react-query';
import { Link as RouterLink, useSearchParams } from 'react-router';
import { Box, Button, Paper, Stack, Tab, Tabs, Typography } from '@mui/material';
import { api } from '../../api/client';
import type { Visit } from '../../api/types';
import { Empty, ErrorNote, Loading, PageHeader, StatusChip } from '../../components/ui';
import { slotLabel } from '../../time/ist';
import { tokens } from '../../theme';

/** /visits (F19): upcoming and past visits with their reference codes. */
export function Visits() {
  const [params, setParams] = useSearchParams();
  const scope = params.get('scope') === 'past' ? 'past' : 'upcoming';
  const visits = useQuery({
    queryKey: ['visits', scope],
    queryFn: () => api<Visit[]>(`/appointments?scope=${scope}`),
  });
  return (
    <>
      <PageHeader title="My visits" actions={<Button component={RouterLink} to="/find" variant="contained">Book a visit</Button>} />
      <Tabs value={scope} onChange={(_, v) => setParams({ scope: v })} sx={{ mb: 2 }}>
        <Tab value="upcoming" label="Upcoming" />
        <Tab value="past" label="Past and cancelled" />
      </Tabs>
      {visits.isLoading && <Loading />}
      <ErrorNote error={visits.error} onRetry={() => visits.refetch()} />
      {visits.data?.length === 0 && (
        <Empty title={scope === 'upcoming' ? 'No upcoming visits' : 'Nothing here yet'}>
          {scope === 'upcoming' && 'Find a time to book your next visit.'}
        </Empty>
      )}
      <Stack sx={{ gap: 1.5 }}>
        {visits.data?.map((v) => <VisitCard key={v.id} v={v} />)}
      </Stack>
    </>
  );
}

export function VisitCard({ v }: { v: Visit }) {
  return (
    <Paper component={RouterLink} to={`/visits/${v.id}`}
      sx={{ p: 2.5, display: 'flex', gap: 2, alignItems: 'center', flexWrap: 'wrap', textDecoration: 'none',
        color: 'inherit', '&:hover': { borderColor: tokens.brand } }}>
      <Box sx={{ flex: '1 1 300px' }}>
        <Typography sx={{ fontWeight: 800, fontSize: 20, color: tokens.brand }}>{slotLabel(v.startAt, v.endAt)}</Typography>
        <Typography color="text.secondary">{v.doctorName} · {v.specialty} · {v.location}</Typography>
      </Box>
      <Typography variant="body2" sx={{ fontFamily: 'monospace' }}>{v.referenceCode}</Typography>
      <StatusChip status={v.status} />
      {v.openCase && <StatusChip status="DISRUPTED" label="Needs a new time" />}
      {v.earlierEntryId && <StatusChip status="WAITING" label="Asked for earlier" />}
    </Paper>
  );
}
