import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Box, Button, Stack, Typography } from '@mui/material';
import { api } from '../../api/client';
import type { Vacancy } from '../../api/types';
import { useAction } from '../../api/useAction';
import { say } from '../../components/toast';
import { Empty, ErrorNote, Loading, PageHeader, Row, Rows, Segmented, Status, TimeLeft, display } from '../../components/ui';
import { dayLabel, istDate, timeIst, todayIst } from '../../time/ist';
import type { Tone } from '../../words';
import { TodoTabs } from './Tasks';

type Filter = 'REVIEW' | 'RECOVERY' | 'PUBLIC' | 'FILLED' | 'UNFILLED';
const FILTERS: [Filter, string][] = [['REVIEW', 'To decide'], ['RECOVERY', 'Being offered'], ['PUBLIC', 'Open to everyone'], ['FILLED', 'Filled'], ['UNFILLED', 'Not filled']];
const FILLED: Record<string, string> = { WAITLIST: 'Filled from the waiting list', PUBLIC: 'Booked by a patient', STAFF: 'Booked by the clinic' };

function why(v: Vacancy): string {
  const who = v.sourcePatientAlias;
  const cause = v.cause === 'NEW_CAPACITY' ? 'New hours' : v.cause === 'MOVE_RELEASE' ? `${who ?? 'A patient'} moved to another time` : `${who ?? 'A patient'} cancelled`;
  return v.offersMade ? `${cause}. Offered to ${v.offersMade} ${v.offersMade === 1 ? 'person' : 'people'}.` : `${cause}.`;
}

function stateOf(v: Vacancy): [string, Tone] {
  switch (v.status) {
    case 'RECOVERY': return v.pendingOfferPatientAlias ? [`With ${v.pendingOfferPatientAlias} until ${timeIst(v.pendingOfferExpiresAt!)}`, 'warn'] : ['Finding the next person', 'warn'];
    case 'PUBLIC': return ['Open to everyone', 'on'];
    case 'FILLED': return [FILLED[v.filledChannel ?? ''] ?? 'Filled', 'on'];
    default: return ['Not filled', 'quiet'];
  }
}

/** /admin/vacancies (F26, A-01): freed times. One freed by a move waits here before it goes anywhere. */
export function Vacancies() {
  const [status, setStatus] = useState<Filter>('REVIEW');
  const list = useQuery({ queryKey: ['vacancies', status], queryFn: () => api<{ items: Vacancy[] }>(`/admin/vacancies?status=${status}`) });
  const release = useAction({ invalidate: [['vacancies'], ['board'], ['slots']] });
  const send = (v: Vacancy, target: string, done: string) => release.mutate({ path: `/admin/vacancies/${v.id}/release`, json: { target } }, { onSuccess: () => say(done) });
  return (
    <>
      <PageHeader tight title="To do" />
      <TodoTabs />
      <Segmented label="Freed times" value={status} onChange={setStatus} options={FILTERS} />
      {list.isLoading && <Loading />}
      <ErrorNote error={list.error ?? release.error} />
      {list.data?.items.length === 0 && <Empty title={status === 'REVIEW' ? 'No freed times to decide on' : 'Nothing here'} />}
      <Rows open label="Freed times">
        {list.data?.items.map((v) => (
          <Row key={v.id} sx={{ py: 4 }}>
            <Box component="span" sx={{ ...display, fontSize: 36, width: 110 }}>{timeIst(v.startAt)}</Box>
            <Box sx={{ flex: '1 1 300px' }}>
              <Typography variant="h2" sx={{ fontSize: 22 }}>{istDate(v.startAt) === todayIst() ? 'Today' : dayLabel(v.startAt)} with {v.doctorName}</Typography>
              <Typography color="textSecondary" sx={{ mt: 0.5 }}>{why(v)}</Typography>
            </Box>
            {v.status === 'REVIEW' ? (
              <Stack direction="row" sx={{ gap: '8px 16px', alignItems: 'center', flexWrap: 'wrap' }}>
                {v.reviewDueAt && <Box component="span" sx={{ color: 'text.secondary' }}>Opens to everyone in <TimeLeft until={v.reviewDueAt} /></Box>}
                <Button size="small" variant="contained" disabled={release.isPending} onClick={() => send(v, 'WAITLIST', 'Offered to the waiting list.')}>Offer to waiting list</Button>
                <Button size="small" variant="outlined" disabled={release.isPending} onClick={() => send(v, 'PUBLIC', 'The time is open to everyone.')}>Open to everyone</Button>
              </Stack>
            ) : <Status wrap word={stateOf(v)} />}
          </Row>
        ))}
      </Rows>
    </>
  );
}
