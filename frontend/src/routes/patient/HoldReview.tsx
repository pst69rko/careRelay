import { useQuery } from '@tanstack/react-query';
import { Link as RouterLink, useNavigate, useParams } from 'react-router';
import { Alert, Box, Button, Paper, Stack, Typography } from '@mui/material';
import { api } from '../../api/client';
import type { Booked, Hold } from '../../api/types';
import { useAction } from '../../api/useAction';
import { Countdown, ErrorNote, Loading, PageHeader, errorText, useSecondsLeft } from '../../components/ui';
import { slotLabel } from '../../time/ist';
import { tokens } from '../../theme';

/**
 * /find/hold/:holdId (F14-F18): the time is held for 5 minutes. The countdown uses server time. For a move the
 * current visit is shown and stays booked until confirmation.
 */
export function HoldReview() {
  const { holdId } = useParams();
  const navigate = useNavigate();
  const hold = useQuery({ queryKey: ['hold', holdId], queryFn: () => api<Hold>(`/holds/${holdId}`) });
  const confirm = useAction<Booked>({
    invalidate: [['visits'], ['slots']],
    onSuccess: (b) => navigate(`/visits/${b.appointmentId}?booked=1`),
  });
  const release = useAction({ invalidate: [['slots']], onSuccess: () => navigate('/find') });
  const left = useSecondsLeft(hold.data?.expiresAt);

  if (hold.isLoading) return <Loading />;
  if (hold.isError || !hold.data) return <ErrorNote error={hold.error} onRetry={() => hold.refetch()} />;
  const h = hold.data;
  const active = h.state === 'ACTIVE' && left > 0;
  const move = !!h.priorVisitId;

  return (
    <>
      <PageHeader title={move ? 'Confirm your new time' : 'Confirm your visit'}
        intro="We are holding this time for you. Nobody else can take it until the timer runs out." />
      <Paper sx={{ p: 3, maxWidth: 720 }}>
        <Stack direction="row" sx={{ justifyContent: 'space-between', flexWrap: 'wrap', gap: 2 }}>
          <Box>
            <Typography variant="body2" color="text.secondary" sx={{ fontWeight: 700 }}>
              {move ? 'New time' : 'Your time'}
            </Typography>
            <Typography sx={{ fontSize: 26, fontWeight: 800, color: tokens.brand }}>
              {slotLabel(h.startAt, h.endAt)}
            </Typography>
            <Typography color="text.secondary">{h.doctorName} · {h.location}</Typography>
            {h.patientAlias && <Typography variant="body2" color="text.secondary">For patient {h.patientAlias}</Typography>}
          </Box>
          <Countdown until={h.expiresAt} label="Held for" />
        </Stack>
        {move && h.currentVisit && (
          <Alert severity="info" sx={{ mt: 2 }}>
            Your current visit ({h.currentVisit.referenceCode}, {slotLabel(h.currentVisit.startAt, h.currentVisit.endAt)})
            stays booked until you confirm. Confirming moves it; there is no gap and no double booking.
          </Alert>
        )}
        {!active && (
          <Alert severity="warning" sx={{ mt: 2 }}>
            This hold has ended and the time was released. Please choose a time again.
          </Alert>
        )}
        {confirm.isError && <Alert severity="error" sx={{ mt: 2 }}>{errorText(confirm.error)}</Alert>}
        <Stack direction="row" sx={{ mt: 3, gap: 1.5, flexWrap: 'wrap' }}>
          <Button variant="contained" size="large" disabled={!active || confirm.isPending}
            onClick={() => confirm.mutate({ path: `/holds/${h.holdId}/confirm` })}>
            {move ? 'Confirm the move' : 'Confirm booking'}
          </Button>
          {active ? (
            <Button variant="outlined" size="large" disabled={release.isPending}
              onClick={() => release.mutate({ path: `/holds/${h.holdId}`, method: 'DELETE' })}>
              Release and choose another
            </Button>
          ) : (
            <Button component={RouterLink} to="/find" variant="outlined" size="large">Choose a time</Button>
          )}
        </Stack>
      </Paper>
    </>
  );
}
