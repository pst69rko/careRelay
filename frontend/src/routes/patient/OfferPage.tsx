import type { ReactNode } from 'react';
import { Link as RouterLink, useParams } from 'react-router';
import { useQuery } from '@tanstack/react-query';
import { Alert, Box, Button, Stack, Typography } from '@mui/material';
import { api } from '../../api/client';
import type { Offer } from '../../api/types';
import { useAction } from '../../api/useAction';
import { useMe } from '../../auth/useMe';
import { Dial, ErrorNote, Loading, display, errorText, onPine, onPineLink, useSecondsLeft } from '../../components/ui';
import { useLiveUpdates } from '../../live/useLiveUpdates';
import { relativeWhen, shortDay, timeIst, dayAt } from '../../time/ist';
import { tokens } from '../../theme';

/**
 * /inbox/offers/:offerId (F28-F30): one exclusive offer with a hard deadline, alone on the screen. A late reply is
 * always refused, and the patient's current visit is never touched unless they say yes.
 */
export function OfferPage() {
  const { offerId } = useParams();
  const { data: me } = useMe();
  useLiveUpdates(!!me);
  const home = me?.role === 'ADMIN' ? '/admin/board' : '/visits';
  const offer = useQuery({ queryKey: ['offer', offerId], queryFn: () => api<Offer>(`/offers/${offerId}`) });
  const reply = useAction<{ status: string; appointmentId: string | null; referenceCode: string | null }>({
    invalidate: [['offer', offerId], ['offers'], ['visits'], ['waitlist'], ['inbox']],
  });
  const left = useSecondsLeft(offer.data?.expiresAt);
  const o = offer.data;

  const shell = (children: ReactNode) => (
    <Box sx={{ minHeight: '100vh', boxSizing: 'border-box', bgcolor: tokens.pine, color: '#fff', display: 'flex', flexDirection: 'column',
      alignItems: 'center', px: { xs: 2.5, sm: 4 }, pt: 2, pb: 9, textAlign: 'center' }}>
      <Stack direction="row" sx={{ width: '100%', maxWidth: 1152, justifyContent: 'space-between', alignItems: 'center' }}>
        <Box component="span" sx={{ ...display, fontSize: 25 }}>CareRelay</Box>
        <Button variant="text" component={RouterLink} to={home} sx={onPineLink}>{o?.status === 'PENDING' && left > 0 ? 'Decide later' : 'Close'}</Button>
      </Stack>
      <Box component="main" sx={{ width: '100%', maxWidth: 680, my: 'auto', pt: 5 }}>{children}</Box>
    </Box>
  );
  const h1 = { fontSize: 'clamp(2.375rem, 5vw, 3.5rem)' };
  const sub = { mt: 2, fontSize: 18, color: '#DDEBE2' };

  if (offer.isLoading) return shell(<Loading />);
  if (!o) return shell(<ErrorNote error={offer.error} onRetry={() => offer.refetch()} />);

  const open = o.status === 'PENDING' && left > 0;
  const keep = o.currentVisit ? `Your visit on ${dayAt(o.currentVisit.startAt)} has not changed.` : 'Your booked visits have not changed.';
  const send = (decision: 'ACCEPT' | 'DECLINE') => reply.mutate({ path: `/offers/${o.id}/reply`, json: { decision, version: o.version } });
  const end = (title: string, text: ReactNode) => shell(
    <>
      <Typography variant="h1" sx={h1}>{title}</Typography>
      <Typography sx={sub}>{text}</Typography>
      <Button variant="contained" component={RouterLink} to={home} sx={{ ...(onPine as object), mt: 4.5 }}>{me?.role === 'ADMIN' ? 'Back to the front desk' : 'See my visits'}</Button>
    </>,
  );

  const answer = reply.data?.status ?? o.status;
  if (answer === 'ACCEPTED') {
    const when = relativeWhen(o.startAt);
    return end('It is yours', <>
      {when.charAt(0).toUpperCase() + when.slice(1)} with {o.doctorName}.{reply.data?.referenceCode && ` Your reference is ${reply.data.referenceCode}.`}
      {o.currentVisit && ` Your visit on ${dayAt(o.currentVisit.startAt)} is released.`}</>);
  }
  if (answer === 'DECLINED') return end('No problem', `${keep} You keep your place on the list.`);
  if (!open) return end('This offer has ended', keep);

  return shell(
    <>
      <Dial dark until={o.expiresAt} total={(Date.parse(o.expiresAt) - Date.parse(o.offeredAt)) / 1000} caption="left to reply" />
      <Typography variant="h1" sx={{ ...h1, mt: 4 }}>{o.doctorName} can see you {relativeWhen(o.startAt)}</Typography>
      <Typography sx={sub}>
        {o.durationMinutes} minutes, {o.location}.
        {o.currentVisit && <> It would replace your visit on {dayAt(o.currentVisit.startAt)} (<Box component="span" sx={{ whiteSpace: 'nowrap' }}>{o.currentVisit.referenceCode}</Box>).</>}
      </Typography>
      {reply.isError && <Alert severity="warning" sx={{ mt: 3, textAlign: 'left' }}>{errorText(reply.error)}</Alert>}
      <Stack direction="row" sx={{ mt: 4.5, gap: 1.5, justifyContent: 'center', flexWrap: 'wrap' }}>
        <Button variant="contained" sx={onPine} disabled={reply.isPending} onClick={() => send('ACCEPT')}>Yes, take {timeIst(o.startAt)}</Button>
        <Button variant="outlined" disabled={reply.isPending} onClick={() => send('DECLINE')}
          sx={{ color: '#fff', borderColor: '#7FA595', '&:hover': { bgcolor: tokens.pine2, borderColor: '#7FA595' } }}>
          {o.currentVisit ? `No, keep ${shortDay(o.currentVisit.startAt)}` : 'No, thank you'}
        </Button>
      </Stack>
      <Typography sx={{ mt: 3, color: tokens.onPine }}>
        {o.currentVisit ? 'If you do nothing, your visit stays as it is.' : 'If you do nothing, it goes to the next person.'}
      </Typography>
    </>,
  );
}
