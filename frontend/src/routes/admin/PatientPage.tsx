import { useState } from 'react';
import { Link as RouterLink, useParams } from 'react-router';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { Box, Button, Link, Stack, Typography } from '@mui/material';
import { api } from '../../api/client';
import type { Bill, PatientRecord, PatientSummary, Visit, WaitEntry } from '../../api/types';
import { useAction } from '../../api/useAction';
import { say } from '../../components/toast';
import { ConfirmPopup, ErrorNote, Loading, PageHeader, Row, Rows, Status } from '../../components/ui';
import { dayLabel, shortWhen } from '../../time/ist';
import { billWord, contactBy, rupees, visitWord, type Tone } from '../../words';
import { BillPanel } from './BillPanel';
import { EditPatient } from './Patients';

const MESSAGES: Record<PatientSummary['messages'], [string, Tone]> = {
  ON: ['Gets WhatsApp messages', 'on'], OFF: ['Has not agreed to messages', 'quiet'], STOPPED: ['Asked to stop messages', 'warn'],
};
const BILLABLE = ['BOOKED', 'CHECKED_IN', 'IN_PROGRESS', 'COMPLETED'];

/** /admin/patients/:id: why this patient came each time, what they paid, and what is ahead. */
export function PatientPage() {
  const { id } = useParams();
  const qc = useQueryClient();
  const record = useQuery({ queryKey: ['record', id], queryFn: () => api<PatientRecord>(`/patients/${id}/record`) });
  const bills = useQuery({ queryKey: ['bills', id], queryFn: () => api<Bill[]>(`/admin/bills?patientId=${id}`) });
  const waiting = useQuery({ queryKey: ['waitlist', id], queryFn: () => api<WaitEntry[]>(`/waitlist?patientId=${id}`) });
  const [editing, setEditing] = useState(false);
  const [billing, setBilling] = useState<Visit | null>(null);
  const [leaving, setLeaving] = useState<WaitEntry | null>(null);
  const leave = useAction({ invalidate: [['waitlist']], onSuccess: () => { setLeaving(null); say('Taken off the waiting list.'); } });

  if (!record.data) return record.isError ? <ErrorNote error={record.error} onRetry={() => record.refetch()} /> : <Loading />;
  const { patient: p, upcoming, history } = record.data;
  const billOf = (v: Visit) => bills.data?.find((b) => b.visitId === v.id && b.status !== 'CANCELLED');
  const due = bills.data?.reduce((sum, b) => sum + b.due, 0) ?? 0;
  const entries = waiting.data?.filter((e) => e.status === 'ACTIVE') ?? [];

  const visitRow = (v: Visit) => {
    const bill = billOf(v);
    return (
      <Row key={v.id} sx={{ py: 2.5, alignItems: 'flex-start' }}>
        <Box sx={{ flex: '0 0 190px' }}>
          <Link component={RouterLink} to={`/visits/${v.id}`}>{shortWhen(v.startAt)}</Link>
          <Typography variant="body2" color="textSecondary">{v.referenceCode}</Typography>
        </Box>
        <Box sx={{ flex: '1 1 280px' }}>
          <Typography sx={{ fontSize: 18 }}>{v.purpose ?? 'No reason noted'}</Typography>
          <Typography color="textSecondary">{v.doctorName}, {v.specialty}</Typography>
        </Box>
        <Box sx={{ flex: '0 1 170px' }}><Status word={visitWord(v.status)} wrap /></Box>
        <Box sx={{ flex: '0 0 190px', textAlign: { sm: 'right' } }}>
          {bill ? <>
            <Button variant="text" sx={{ minHeight: 24 }} onClick={() => setBilling(v)}>{rupees(bill.total)}</Button>
            <Box><Status word={billWord(bill.status)} /></Box>
          </> : BILLABLE.includes(v.status) && bills.data && <Button variant="text" sx={{ minHeight: 24 }} onClick={() => setBilling(v)}>Add a bill</Button>}
        </Box>
      </Row>
    );
  };

  return (
    <>
      <PageHeader title={p.alias} intro={p.whatsappNumber ?? 'No WhatsApp number'} actions={<>
        <Button variant="text" onClick={() => setEditing(true)}>Edit details</Button>
        <Button variant="text" component={RouterLink} to={`/admin/whatsapp/${p.id}`}>See messages</Button>
        <Button variant="contained" component={RouterLink} to={`/find?patientId=${p.id}`}>Book a visit</Button>
      </>} />
      <Stack direction="row" sx={{ gap: '12px 40px', flexWrap: 'wrap', mb: 6 }}>
        <Status word={MESSAGES[p.messages]} />
        {due > 0 && <Status word={[`${rupees(due)} still to pay`, 'warn']} />}
      </Stack>
      <ErrorNote error={bills.error ?? waiting.error} />

      {entries.length > 0 && (
        <Section title="On the waiting list">
          {entries.map((e) => (
            <Row key={e.id} sx={{ py: 2.5 }}>
              <Box sx={{ flex: '1 1 320px' }}>
                <Typography sx={{ fontSize: 18 }}>{e.type === 'EARLIER' ? 'An earlier time' : 'A visit'} with {e.doctorName}</Typography>
                <Typography color="textSecondary">{dayLabel(e.from)} to {dayLabel(e.to)}, by {contactBy(e.channel)}</Typography>
              </Box>
              {e.pendingOfferId && <Status word={['Waiting for their answer', 'warn']} />}
              <Button variant="text" onClick={() => setLeaving(e)}>Take off the list</Button>
            </Row>
          ))}
        </Section>
      )}
      <Section title="Coming up" empty={upcoming.length === 0 && 'No visit booked.'}>{upcoming.map(visitRow)}</Section>
      <Section title="Past visits" empty={history.length === 0 && 'This is their first time at the clinic.'}>{history.map(visitRow)}</Section>

      {editing && <EditPatient patient={p} onClose={() => setEditing(false)} onSaved={() => qc.invalidateQueries({ queryKey: ['record', id] })} />}
      {billing && <BillPanel visit={billing} bill={billOf(billing)} onClose={() => setBilling(null)} />}
      {leaving && (
        <ConfirmPopup title={`Take ${p.alias} off the list?`} confirmLabel="Take off the list" keepLabel="Keep them on it" busy={leave.isPending}
          onClose={() => setLeaving(null)} onConfirm={() => leave.mutate({ path: `/waitlist/${leaving.id}`, method: 'DELETE' })}>
          <Typography color="textSecondary">They lose their place with {leaving.doctorName}. Booked visits do not change.</Typography>
          <ErrorNote error={leave.error} />
        </ConfirmPopup>
      )}
    </>
  );
}

function Section({ title, empty, children }: { title: string; empty?: string | false; children: React.ReactNode }) {
  return (
    <Box component="section" sx={{ mb: 7 }}>
      <Typography variant="h2" sx={{ mb: 2 }}>{title}</Typography>
      {empty ? <Typography color="textSecondary">{empty}</Typography> : <Rows label={title}>{children}</Rows>}
    </Box>
  );
}
