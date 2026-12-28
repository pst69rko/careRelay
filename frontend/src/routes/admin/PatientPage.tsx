import { useState } from 'react';
import { Link as RouterLink, useParams } from 'react-router';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { Box, Button, Link, Stack, Typography } from '@mui/material';
import { api } from '../../api/client';
import type { Bill, PatientRecord, PatientSummary, Visit, WaitEntry } from '../../api/types';
import { useAction } from '../../api/useAction';
import { AddReportPanel, ReportChips, useReports } from '../../components/Reports';
import { say } from '../../components/toast';
import { Choices, ConfirmPopup, ErrorNote, Loading, PageHeader, Row, Rows, Status } from '../../components/ui';
import { dayLabel, relativeWhen, serverNow, shortDay, shortWhen } from '../../time/ist';
import { CANCEL_REASONS, billWord, contactBy, firstName, isActive, rupees, visitWord, type Tone } from '../../words';
import { AFTER_VISIT } from './AppointmentPanel';
import { BillPanel } from './BillPanel';
import { EditPatient } from './Patients';

const MESSAGES: Record<PatientSummary['messages'], [string, Tone]> = {
  ON: ['Gets WhatsApp messages', 'on'], OFF: ['Has not agreed to messages', 'quiet'], STOPPED: ['Asked to stop messages', 'warn'],
};
const takesPapers = (v: Visit) => isActive(v.status) || v.status === 'COMPLETED';

/** /admin/patients/:id: why this patient came each time, what they paid, and what is ahead. */
export function PatientPage() {
  const { id } = useParams();
  const qc = useQueryClient();
  const record = useQuery({ queryKey: ['record', id], queryFn: () => api<PatientRecord>(`/patients/${id}/record`) });
  const bills = useQuery({ queryKey: ['bills', id], queryFn: () => api<Bill[]>(`/admin/bills?patientId=${id}`) });
  const waiting = useQuery({ queryKey: ['waitlist', id], queryFn: () => api<WaitEntry[]>(`/waitlist?patientId=${id}`) });
  const [editing, setEditing] = useState(false);
  const [billing, setBilling] = useState<Visit | null>(null);
  const reports = useReports(id);
  const [adding, setAdding] = useState<Visit | null>(null);
  const [cancelling, setCancelling] = useState<Visit | null>(null);
  const [leaving, setLeaving] = useState<WaitEntry | null>(null);
  const leave = useAction({ invalidate: [['waitlist']], onSuccess: () => { setLeaving(null); say('Taken off the waiting list.'); } });

  if (!record.data) return record.isError ? <ErrorNote error={record.error} onRetry={() => record.refetch()} /> : <Loading />;
  const { patient: p, upcoming, history } = record.data;
  const billOf = (v: Visit) => bills.data?.find((b) => b.visitId === v.id && b.status !== 'CANCELLED');
  const due = bills.data?.reduce((sum, b) => sum + b.due, 0) ?? 0;
  const entries = waiting.data?.filter((e) => e.status === 'ACTIVE') ?? [];

  const about = (v: Visit) => [v.doctorName, v.specialty].filter(Boolean).join(', ');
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
          <Typography color="textSecondary">{about(v)}</Typography>
          <Stack direction="row" sx={{ gap: '8px 12px', flexWrap: 'wrap', alignItems: 'center', mt: 1.25, '&:empty': { display: 'none' } }}>
            <ReportChips reports={reports.of(v.id)} about={`${shortDay(v.startAt)}, ${v.doctorName}`} canRemove />
            {takesPapers(v) && <Button variant="text" sx={{ minHeight: 36, fontSize: 14 }} onClick={() => setAdding(v)}>Add a report</Button>}
          </Stack>
        </Box>
        <Box sx={{ flex: '0 1 170px' }}><Status word={visitWord(v.status)} wrap /></Box>
        <Box sx={{ flex: '0 0 190px', textAlign: { sm: 'right' } }}>
          {bill ? <>
            <Button variant="text" sx={{ minHeight: 24 }} onClick={() => setBilling(v)}>{rupees(bill.total)}</Button>
            <Box><Status word={billWord(bill.status)} /></Box>
          </> : takesPapers(v) && bills.data && <Button variant="text" sx={{ minHeight: 24 }} onClick={() => setBilling(v)}>Add a bill</Button>}
          {isActive(v.status) && !v.openCase && <Box><Button variant="text" color="error" sx={{ minHeight: 36 }} onClick={() => setCancelling(v)}>Cancel appointment</Button></Box>}
        </Box>
      </Row>
    );
  };

  return (
    <>
      <PageHeader title={p.alias} intro={p.whatsappNumber ?? 'No WhatsApp number'} actions={<>
        <Button variant="text" onClick={() => setEditing(true)}>Edit details</Button>
        <Button variant="text" component={RouterLink} to={`/admin/whatsapp/${p.id}`}>See messages</Button>
        <Button variant="contained" component={RouterLink} to={`/admin/bookings?patientId=${p.id}`}>Book a visit</Button>
      </>} />
      <Stack direction="row" sx={{ gap: '12px 40px', flexWrap: 'wrap', mb: 6 }}>
        <Status word={MESSAGES[p.messages]} />
        {due > 0 && <Status word={[`${rupees(due)} still to pay`, 'warn']} />}
      </Stack>
      <ErrorNote error={bills.error ?? waiting.error ?? reports.error} />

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
      <Section title="Past visits" empty={history.length === 0 && 'This is their first time here.'}>{history.map(visitRow)}</Section>

      {editing && <EditPatient patient={p} onClose={() => setEditing(false)} onSaved={() => qc.invalidateQueries({ queryKey: ['record', id] })} />}
      {adding && <AddReportPanel visit={adding} about={`${p.alias}, ${shortWhen(adding.startAt)} with ${adding.doctorName}`} onClose={() => setAdding(null)} />}
      {cancelling && <CancelPopup visit={cancelling} patient={p} onClose={() => setCancelling(null)} />}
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

function CancelPopup({ visit: v, patient, onClose }: { visit: Visit; patient: PatientSummary; onClose: () => void }) {
  const started = new Date(v.startAt) <= serverNow();
  const [reason, setReason] = useState(started ? 'DID_NOT_COME' : 'PATIENT_OTHER');
  const first = firstName(patient.alias);
  const cancel = useAction({ invalidate: AFTER_VISIT, onSuccess: () => {
    say(reason === 'DID_NOT_COME' ? 'Cancelled.' : patient.messages === 'ON' ? `Cancelled. ${first} gets a WhatsApp message.` : `Cancelled. Please tell ${first}.`); onClose(); } });
  const when = relativeWhen(v.startAt);
  return (
    <ConfirmPopup title="Cancel this appointment?" confirmLabel="Cancel appointment" keepLabel="Keep it" busy={cancel.isPending} onClose={onClose}
      onConfirm={() => cancel.mutate({ path: `/appointments/${v.id}/cancel`, json: { reasonCode: reason, version: v.version } })}>
      <Typography color="textSecondary" sx={{ mb: 1.5 }}>{when.charAt(0).toUpperCase() + when.slice(1)} with {v.doctorName}. If someone waits for this doctor, the time shows on the front desk to fill.</Typography>
      <Choices label="Why is it cancelled?" value={reason} onChange={setReason} options={CANCEL_REASONS.filter(([code]) => started || code !== 'DID_NOT_COME')} />
      <ErrorNote error={cancel.error} />
    </ConfirmPopup>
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
