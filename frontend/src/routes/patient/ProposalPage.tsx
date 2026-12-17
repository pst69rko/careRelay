import { useQuery } from '@tanstack/react-query';
import { Link as RouterLink, useParams } from 'react-router';
import { Alert, Box, Button, Paper, Stack, Typography } from '@mui/material';
import { api } from '../../api/client';
import type { Proposal } from '../../api/types';
import { useAction } from '../../api/useAction';
import { Countdown, ErrorNote, Loading, PageHeader, StatusChip, errorText } from '../../components/ui';
import { slotLabel } from '../../time/ist';
import { tokens } from '../../theme';

/** /inbox/proposals/:id (P1): the clinic proposes a replacement time for a visit it had to cancel. */
export function ProposalPage() {
  const { id } = useParams();
  const p = useQuery({ queryKey: ['proposal', id], queryFn: () => api<Proposal>(`/proposals/${id}`) });
  const reply = useAction<{ state: string; appointmentId: string | null; referenceCode: string | null }>({
    invalidate: [['proposal', id], ['visits']],
  });
  if (p.isLoading) return <Loading />;
  if (p.isError || !p.data) return <ErrorNote error={p.error} onRetry={() => p.refetch()} />;
  const x = p.data;
  const open = x.state === 'ACTIVE';
  return (
    <>
      <PageHeader title="A new time for your visit"
        intro="The doctor is unavailable at your original time. Reception has reserved this time for you." />
      <Paper sx={{ p: 3, maxWidth: 760 }}>
        <Stack direction="row" sx={{ justifyContent: 'space-between', gap: 2, flexWrap: 'wrap' }}>
          <Box>
            <Typography variant="body2" color="text.secondary">Proposed time</Typography>
            <Typography sx={{ fontSize: 26, fontWeight: 800, color: tokens.brand }}>{slotLabel(x.startAt, x.endAt)}</Typography>
            <Typography color="text.secondary">{x.doctorName} · {x.location}</Typography>
            <Typography variant="body2" color="text.secondary" sx={{ mt: 1 }}>
              Instead of {x.referenceCode} on {slotLabel(x.originalStartAt, x.originalStartAt)}
            </Typography>
          </Box>
          {open ? <Countdown until={x.expiresAt} label="Reply within" /> : <StatusChip status={x.state} />}
        </Stack>
        {reply.isSuccess && reply.data.appointmentId && (
          <Alert severity="success" sx={{ mt: 2 }}>
            Booked ({reply.data.referenceCode}). <RouterLink to={`/visits/${reply.data.appointmentId}`}>See the visit</RouterLink>
          </Alert>
        )}
        {reply.isSuccess && !reply.data.appointmentId && (
          <Alert severity="info" sx={{ mt: 2 }}>Thanks. Reception will contact you about another time.</Alert>
        )}
        {reply.isError && <Alert severity="warning" sx={{ mt: 2 }}>{errorText(reply.error)}</Alert>}
        <Stack direction="row" sx={{ mt: 3, gap: 1.5 }}>
          <Button variant="contained" disabled={!open || reply.isPending}
            onClick={() => reply.mutate({ path: `/proposals/${x.id}/reply`, json: { decision: 'ACCEPT' } })}>Accept this time</Button>
          <Button variant="outlined" disabled={!open || reply.isPending}
            onClick={() => reply.mutate({ path: `/proposals/${x.id}/reply`, json: { decision: 'DECLINE' } })}>Not suitable</Button>
        </Stack>
      </Paper>
    </>
  );
}
