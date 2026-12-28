import { useNavigate, useParams, useSearchParams } from 'react-router';
import { useQuery } from '@tanstack/react-query';
import { Alert, Box, Button, Dialog, Stack, Typography } from '@mui/material';
import { api } from '../../api/client';
import type { Booked, Hold } from '../../api/types';
import { useAction } from '../../api/useAction';
import { useMe } from '../../auth/useMe';
import { Countdown, ErrorNote, Loading, errorText, useSecondsLeft } from '../../components/ui';
import { dayAt, istDate, timeIst, whenIst } from '../../time/ist';
import { tokens } from '../../theme';

const HOLD_SECONDS = 300;

/**
 * /find/hold/:holdId (F14-F18): the confirmation on top of the search. The time is held for 5 minutes by server time.
 * For a move, the current visit stays booked until this is confirmed.
 */
export function HoldReview() {
  const { holdId } = useParams();
  const [params] = useSearchParams();
  const navigate = useNavigate();
  const { data: me } = useMe();
  const staff = me?.role === 'ADMIN';
  const back = () => navigate(`/find?${params.toString()}`, { replace: true });
  const hold = useQuery({ queryKey: ['hold', holdId], queryFn: () => api<Hold>(`/holds/${holdId}`) });
  const confirm = useAction<Booked>({ invalidate: [['visits'], ['visit'], ['slots'], ['board'], ['cases']] });
  const release = useAction({ invalidate: [['slots']] });
  const left = useSecondsLeft(hold.data?.expiresAt);

  const h = hold.data;
  const move = !!h?.priorVisitId;
  const booked = confirm.data ?? (h?.state === 'CONSUMED' ? h : null);
  const reference = confirm.data?.referenceCode;
  const active = h?.state === 'ACTIVE' && left > 0;
  const done = () => navigate(staff ? (h?.caseId ? '/admin/cases' : `/admin/board?date=${h ? istDate(h.startAt) : ''}`) : '/visits');
  const giveUp = () => {
    if (booked) return done();
    if (active) release.mutate({ path: `/holds/${h.holdId}`, method: 'DELETE' });
    back();
  };

  return (
    <Dialog open onClose={giveUp} aria-labelledby="hold-title" fullWidth slotProps={{ paper: { sx: { maxWidth: 520, textAlign: 'center' } } }}>
      {hold.isLoading && <Loading label="Loading your time" />}
      {hold.isError && <Box><ErrorNote error={hold.error} onRetry={() => hold.refetch()} /><Button variant="outlined" onClick={back}>See free times</Button></Box>}

      {h && booked && (
        <>
          <Box component="svg" width="72" height="72" viewBox="0 0 72 72" fill="none" stroke={tokens.pine} strokeWidth="1.5" aria-hidden="true" sx={{ mx: 'auto', mt: 1 }}>
            <circle cx="36" cy="36" r="34" /><path d="M23 37l9 9 18-20" strokeWidth="2" />
          </Box>
          <Typography variant="h2" id="hold-title" sx={{ fontSize: 36, mt: 3 }}>{staff ? (move ? 'Visit moved' : 'Visit booked') : move ? 'Your visit is moved' : 'You are booked'}</Typography>
          <Typography sx={{ mt: 1.5, fontSize: 18 }}>{dayAt(h.startAt)} with {h.doctorName}</Typography>
          <Typography color="textSecondary" sx={{ mt: 0.5 }}>
            {reference && `Reference ${reference}. `}{staff ? `${h.patientAlias} is told about it.` : 'A confirmation is in your inbox.'}
          </Typography>
          <Button variant="contained" sx={{ mt: 3.5 }} onClick={done}>Done</Button>
        </>
      )}

      {h && !booked && active && (
        <>
          <Countdown until={h.expiresAt} total={HOLD_SECONDS} caption={staff ? `held for ${h.patientAlias}` : 'held for you'} />
          <Typography variant="h2" id="hold-title" sx={{ fontSize: { xs: 28, sm: 34 }, mt: 2.5 }}>{whenIst(h.startAt)}</Typography>
          <Typography color="textSecondary" sx={{ mt: 1 }}>{h.doctorName}{staff && ` for ${h.patientAlias}`}, {h.location}, {timeIst(h.startAt)} to {timeIst(h.endAt)}</Typography>
          {h.currentVisit && <Typography color="textSecondary" sx={{ mt: 1 }}>This replaces {dayAt(h.currentVisit.startAt)}.</Typography>}
          {confirm.isError && <Alert severity="error" sx={{ mt: 2, textAlign: 'left' }}>{errorText(confirm.error)}</Alert>}
          <Stack sx={{ mt: 3.5, gap: 0.5 }}>
            <Button variant="contained" disabled={confirm.isPending} onClick={() => confirm.mutate({ path: `/holds/${h.holdId}/confirm` })}>
              {move ? (staff ? 'Move the visit' : 'Move my visit') : staff ? 'Book this visit' : 'Confirm visit'}
            </Button>
            <Button variant="text" sx={{ alignSelf: 'center' }} onClick={giveUp}>Choose another time</Button>
          </Stack>
        </>
      )}

      {h && !booked && !active && (
        <>
          <Typography variant="h2" id="hold-title" sx={{ fontSize: 34 }}>This time was released</Typography>
          <Typography color="textSecondary" sx={{ mt: 1.5, mb: 3.5 }}>
            Times are held for 5 minutes. {move ? 'Your current visit has not changed. ' : ''}Choose a time again.
          </Typography>
          <Button variant="contained" onClick={back}>See free times</Button>
        </>
      )}
    </Dialog>
  );
}
