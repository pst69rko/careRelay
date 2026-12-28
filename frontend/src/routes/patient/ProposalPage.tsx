import { Link as RouterLink, useParams } from 'react-router';
import { useQuery } from '@tanstack/react-query';
import { Alert, Box, Button, Stack, Typography } from '@mui/material';
import { api } from '../../api/client';
import type { Proposal } from '../../api/types';
import { useAction } from '../../api/useAction';
import { ErrorNote, Loading, PageHeader, display, errorText, useSecondsLeft } from '../../components/ui';
import { dayLabel, relativeWhen, timeIst, dayAt } from '../../time/ist';

/** /inbox/proposals/:id (P1): the clinic suggests a replacement for a visit it could not keep. */
export function ProposalPage() {
  const { id } = useParams();
  const p = useQuery({ queryKey: ['proposal', id], queryFn: () => api<Proposal>(`/proposals/${id}`) });
  const reply = useAction<{ state: string; appointmentId: string | null; referenceCode: string | null }>({
    invalidate: [['proposal', id], ['visits'], ['inbox']],
  });
  const left = useSecondsLeft(p.data?.expiresAt);
  if (p.isLoading) return <Loading />;
  if (!p.data) return <ErrorNote error={p.error} onRetry={() => p.refetch()} />;
  const x = p.data;

  const end = (title: string, text: string) => (
    <>
      <PageHeader title={title} intro={text} />
      <Button variant="contained" component={RouterLink} to="/visits">See my visits</Button>
    </>
  );
  if (reply.data?.appointmentId || (!reply.data && x.state === 'CONSUMED'))
    return end('Your visit is moved', `${dayAt(x.startAt)} with ${x.doctorName}. Your reference is ${reply.data?.referenceCode ?? x.referenceCode}.`);
  if (reply.data) return end('The clinic will find another time', `We released this time. The clinic will contact you about your visit with ${x.doctorName}.`);
  if (x.state !== 'ACTIVE' || left === 0)
    return end('This suggestion has ended', `The time is no longer held for you. The clinic will contact you about your visit with ${x.doctorName}.`);

  const send = (decision: 'ACCEPT' | 'DECLINE') => reply.mutate({ path: `/proposals/${x.id}/reply`, json: { decision } });
  return (
    <>
      <Typography variant="h1">{x.doctorName} is away on {dayLabel(x.originalStartAt)}. Would this time suit you?</Typography>
      <Box sx={{ display: 'flex', flexWrap: 'wrap', alignItems: 'flex-end', gap: '32px 96px', mt: 7 }}>
        <Box sx={{ color: 'text.secondary' }}>
          <Typography>Your visit was</Typography>
          <Typography component="p" sx={{ ...display, fontSize: 44, mt: 1, textDecoration: 'line-through', textDecorationThickness: 1 }}>{timeIst(x.originalStartAt)}</Typography>
          <Typography sx={{ mt: 1 }}>{dayLabel(x.originalStartAt)}</Typography>
        </Box>
        <Box>
          <Typography>We are holding</Typography>
          <Typography component="p" sx={{ ...display, fontSize: { xs: 88, sm: 112 }, mt: 1 }}>{timeIst(x.startAt)}</Typography>
          <Typography sx={{ mt: 1, fontSize: 18 }}>{dayLabel(x.startAt)} with {x.doctorName}, {x.location}</Typography>
        </Box>
      </Box>
      {reply.isError && <Alert severity="warning" sx={{ mt: 4 }}>{errorText(reply.error)}</Alert>}
      <Stack direction="row" sx={{ mt: 6, columnGap: 3, rowGap: 1.5, flexWrap: 'wrap', alignItems: 'center' }}>
        <Button variant="contained" disabled={reply.isPending} onClick={() => send('ACCEPT')}>Accept this time</Button>
        <Button variant="outlined" disabled={reply.isPending} onClick={() => send('DECLINE')}>Not suitable</Button>
        <Typography color="textSecondary">Held for you until {relativeWhen(x.expiresAt).replace(/^on /, '')}</Typography>
      </Stack>
    </>
  );
}
