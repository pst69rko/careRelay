import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Alert, Box, Button, Link, Typography } from '@mui/material';
import { api } from '../../api/client';
import type { Board, CallTask } from '../../api/types';
import { useAction } from '../../api/useAction';
import { say } from '../../components/toast';
import { Choices, Empty, ErrorNote, Loading, PageHeader, Popup, Row, Rows, SectionTabs, Segmented, Status, TimeLeft, display, errorText } from '../../components/ui';
import { relativeWhen, todayIst } from '../../time/ist';
import { CALL_OUTCOMES, humanize, labelOf } from '../../words';

export function TodoTabs() {
  const today = todayIst();
  const board = useQuery({ queryKey: ['board', today], queryFn: () => api<Board>(`/admin/board?date=${today}`) });
  return <SectionTabs items={[
    { to: '/admin/tasks', label: 'Calls', count: board.data?.openTasks },
    { to: '/admin/cases', label: 'Visits to rebook', count: board.data?.openCases },
    { to: '/admin/vacancies', label: 'Freed times', count: board.data?.reviewVacancies },
  ]} />;
}

function describe(t: CallTask): { title: string; sub: string } {
  const when = t.slotStart ? relativeWhen(t.slotStart) : '';
  const doctor = t.doctorName ? `With ${t.doctorName}` : '';
  const tries = t.attempts === 0 ? 'Not called yet.' : `${t.attempts} ${t.attempts === 1 ? 'attempt' : 'attempts'}${t.outcome ? `, last: ${labelOf(CALL_OUTCOMES, t.outcome).toLowerCase()}` : ''}.`;
  switch (t.kind) {
    case 'OFFER_CALL': return { title: `Offer ${t.patientAlias ?? 'the patient'} a time ${when}`, sub: `${doctor}, ${t.entryType === 'EARLIER' ? 'earlier time' : 'new visit'}. ${tries}` };
    case 'MESSAGE_FAILED': return { title: `Call ${t.patientAlias}`, sub: t.note ?? 'Their WhatsApp message did not arrive.' };
    case 'CALL_BACK': return { title: `${t.patientAlias} asks for a call`, sub: t.note ?? '' };
    case 'LATE_CANCEL_ALERT': return { title: `${t.patientAlias ?? 'A patient'} cancelled close to the start`, sub: `The time was ${when}. ${doctor}. Too late to offer to anyone.` };
    case 'REVIEW_OVERDUE': return { title: 'A freed time opened to everyone', sub: `${doctor} ${when}. Nobody reviewed it in time.` };
    default: return { title: `${humanize(t.kind)}${t.patientAlias ? `: ${t.patientAlias}` : ''}`, sub: [doctor, when].filter(Boolean).join(' ') };
  }
}

type Filter = 'OPEN' | 'DONE' | 'EXPIRED';

/** /admin/tasks (F29, F30): phone offers to make before their deadline, late-cancel alerts and overdue reviews. */
export function Tasks() {
  const [status, setStatus] = useState<Filter>('OPEN');
  const tasks = useQuery({ queryKey: ['tasks', status], queryFn: () => api<{ items: CallTask[] }>(`/admin/tasks?status=${status}`) });
  const record = useAction({ invalidate: [['tasks'], ['board'], ['vacancies']] });
  const [calling, setCalling] = useState<CallTask | null>(null);
  const [outcome, setOutcome] = useState('REACHED_ACCEPTED');
  const save = (t: CallTask, value: string) => record.mutate({ path: `/admin/tasks/${t.id}/outcome`, json: { outcome: value } }, {
    onSuccess: () => { say(value === 'ACKNOWLEDGED' ? 'Cleared.' : value === 'REACHED_ACCEPTED' ? 'Booked for the patient.' : 'Call recorded.'); setCalling(null); },
  });

  return (
    <>
      <PageHeader tight title="To do" />
      <TodoTabs />
      <Segmented label="Calls" value={status} onChange={setStatus} options={[['OPEN', 'Open'], ['DONE', 'Done'], ['EXPIRED', 'Ended']]} />
      {tasks.isLoading && <Loading />}
      <ErrorNote error={tasks.error ?? (calling ? null : record.error)} />
      {tasks.data?.items.length === 0 && <Empty title={status === 'OPEN' ? 'No calls to make' : 'Nothing here yet'} />}
      <Rows open label="Calls">
        {tasks.data?.items.map((t) => {
          const { title, sub } = describe(t);
          const offer = t.kind === 'OFFER_CALL';
          return (
            <Row key={t.id} sx={{ py: 4 }}>
              <Box sx={{ flex: '1 1 380px' }}>
                <Typography variant="h2" sx={{ fontSize: 25 }}>{title}</Typography>
                <Typography color="textSecondary" sx={{ mt: 0.75, maxWidth: '70ch' }}>{sub}</Typography>
                {t.phone && t.status === 'OPEN' && <Link href={`tel:${t.phone}`} sx={{ display: 'inline-block', mt: 0.75 }}>{t.phone}</Link>}
              </Box>
              {t.status === 'OPEN' ? <>
                {offer && t.dueAt && <TimeLeft until={t.dueAt} sx={{ ...display, fontSize: 30 }} />}
                {offer ? <Button variant="contained" size="small" onClick={() => { record.reset(); setOutcome('REACHED_ACCEPTED'); setCalling(t); }}>Record call</Button>
                  : <Button variant="outlined" size="small" disabled={record.isPending} onClick={() => save(t, 'ACKNOWLEDGED')}>{t.kind === 'MESSAGE_FAILED' || t.kind === 'CALL_BACK' ? 'Done' : 'Got it'}</Button>}
              </> : <Status word={[t.offerStatus === 'ACCEPTED' ? 'Booked' : t.status === 'EXPIRED' ? 'Ended' : t.outcome === 'ACKNOWLEDGED' ? 'Cleared' : labelOf(CALL_OUTCOMES, t.outcome) || 'Done', 'quiet']} />}
            </Row>
          );
        })}
      </Rows>
      {calling && (
        <Popup title="How did the call go?" onClose={() => setCalling(null)}>
          <Typography color="textSecondary" sx={{ mt: 1.5, mb: 2 }}>
            {calling.patientAlias}, {calling.slotStart && relativeWhen(calling.slotStart)} with {calling.doctorName}.
            {calling.dueAt && <> The offer ends in <TimeLeft until={calling.dueAt} />.</>}
          </Typography>
          <Choices label="Call outcome" value={outcome} onChange={setOutcome} options={CALL_OUTCOMES} />
          {record.isError && <Alert severity="error" sx={{ mt: 2 }}>{errorText(record.error)}</Alert>}
          <Button variant="contained" fullWidth sx={{ mt: 3.5 }} disabled={record.isPending} onClick={() => save(calling, outcome)}>Save outcome</Button>
        </Popup>
      )}
    </>
  );
}
