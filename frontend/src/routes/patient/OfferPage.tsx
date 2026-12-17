import { useQuery } from '@tanstack/react-query';
import { Link as RouterLink, useParams } from 'react-router';
import { Alert, Box, Button, Paper, Stack, Typography } from '@mui/material';
import { api } from '../../api/client';
import type { Offer } from '../../api/types';
import { useAction } from '../../api/useAction';
import { Countdown, ErrorNote, Loading, PageHeader, StatusChip, errorText, useSecondsLeft } from '../../components/ui';
import { slotLabel } from '../../time/ist';
import { tokens } from '../../theme';

/**
 * /inbox/offers/:offerId (F28-F30): one exclusive offer with a hard deadline. A late reply is always refused and
 * the patient's current appointment is never touched.
 */
export function OfferPage() {
  const { offerId } = useParams();
  const offer = useQuery({ queryKey: ['offer', offerId], queryFn: () => api<Offer>(`/offers/${offerId}`) });
  const reply = useAction<{ status: string; appointmentId: string | null; referenceCode: string | null }>({
    invalidate: [['offer', offerId], ['visits'], ['waitlist'], ['inbox']],
  });
  const left = useSecondsLeft(offer.data?.expiresAt);
  if (offer.isLoading) return <Loading />;
  if (offer.isError || !offer.data) return <ErrorNote error={offer.error} onRetry={() => offer.refetch()} />;
  const o = offer.data;
  const open = o.status === 'PENDING' && left > 0;
  const send = (decision: 'ACCEPT' | 'DECLINE') =>
    reply.mutate({ path: `/offers/${o.id}/reply`, json: { decision, version: o.version } });

  return (
    <>
      <PageHeader title={o.type === 'EARLIER' ? 'An earlier time is available' : 'A time is available'}
        intro="This time is reserved for you only, until the timer runs out. Then it goes to the next person." />
      <Paper sx={{ p: 3, maxWidth: 760 }}>
        <Stack direction="row" sx={{ justifyContent: 'space-between', gap: 2, flexWrap: 'wrap' }}>
          <Box>
            <Typography sx={{ fontSize: 26, fontWeight: 800, color: tokens.brand }}>{slotLabel(o.startAt, o.endAt)}</Typography>
            <Typography color="text.secondary">{o.doctorName} · {o.location} · {o.durationMinutes} min</Typography>
          </Box>
          {o.status === 'PENDING' ? <Countdown until={o.expiresAt} label="Reply within" /> : <StatusChip status={o.status} />}
        </Stack>
        {o.currentVisit && (
          <Alert severity="info" sx={{ mt: 2 }}>
            Saying yes moves your current visit ({o.currentVisit.referenceCode}, {slotLabel(o.currentVisit.startAt, o.currentVisit.endAt)})
            to this time. Saying no, or not replying, keeps your current visit exactly as it is.
          </Alert>
        )}
        {reply.isSuccess && reply.data?.status === 'ACCEPTED' && (
          <Alert severity="success" sx={{ mt: 2 }}>
            Booked. Your reference is <b>{reply.data.referenceCode}</b>.{' '}
            <RouterLink to={`/visits/${reply.data.appointmentId}`}>See the visit</RouterLink>
          </Alert>
        )}
        {reply.isSuccess && reply.data?.status === 'DECLINED' && (
          <Alert severity="info" sx={{ mt: 2 }}>Thanks, we offered it to the next person. You stay on the list.</Alert>
        )}
        {reply.isError && <Alert severity="warning" sx={{ mt: 2 }}>{errorText(reply.error)}</Alert>}
        {!open && !reply.isSuccess && (
          <Alert severity="warning" sx={{ mt: 2 }}>This offer has ended. Your current appointment is unchanged.</Alert>
        )}
        {!reply.isSuccess && <Stack direction="row" sx={{ mt: 3, gap: 1.5 }}>
          <Button variant="contained" size="large" disabled={!open || reply.isPending} onClick={() => send('ACCEPT')}>
            Yes, book it
          </Button>
          <Button variant="outlined" size="large" disabled={!open || reply.isPending} onClick={() => send('DECLINE')}>
            No, thanks
          </Button>
        </Stack>}
      </Paper>
    </>
  );
}
