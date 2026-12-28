import { useState, type ReactNode } from 'react';
import { Link as RouterLink, useNavigate, useParams, useSearchParams } from 'react-router';
import { useQuery } from '@tanstack/react-query';
import { Alert, Box, Button, Link, Stack, Typography } from '@mui/material';
import { api } from '../../api/client';
import type { VisitDetail as Detail } from '../../api/types';
import { useAction } from '../../api/useAction';
import { useMe } from '../../auth/useMe';
import { ReportChips, useReports } from '../../components/Reports';
import { say } from '../../components/toast';
import { Choices, ErrorNote, Facts, Loading, SidePanel, Status, errorText } from '../../components/ui';
import { serverNow, shortDay, whenIst } from '../../time/ist';
import { bookedBy, isActive, messageWord, reasonWord, visitEvent, visitWord } from '../../words';
import { RefillTime, VisitActions } from '../admin/AppointmentPanel';
import { Board } from '../admin/Board';
import { Visits } from './Visits';

const REASONS: [string, string][] = [
  ['PATIENT_UNWELL', 'I am unwell'],
  ['PATIENT_CONFLICT', 'Something else came up'],
  ['PATIENT_OTHER', 'Other reason'],
];
/** /visits/:id: the visit opens at the side of the page it belongs to, so a link to it also shows that page. */
export function VisitDetail() {
  const { id } = useParams();
  const [params] = useSearchParams();
  const navigate = useNavigate();
  const { data: me } = useMe();
  const staff = me?.role === 'ADMIN';
  const query = params.toString();
  const close = () => navigate((staff ? '/admin/board' : '/visits') + (query ? `?${query}` : ''));
  return (
    <>
      {staff ? <Board /> : <Visits />}
      <VisitPanel key={id} id={id!} staff={staff} onClose={close} />
    </>
  );
}

/** Details, move, cancel, ask for an earlier time, and the visit's history (F19-F21). */
function VisitPanel({ id, staff, onClose }: { id: string; staff: boolean; onClose: () => void }) {
  const detail = useQuery({ queryKey: ['visit', id], queryFn: () => api<Detail>(`/appointments/${id}`) });
  const reports = useReports(staff ? detail.data?.visit.patientId : undefined, !!detail.data);
  const [vacancy, setVacancy] = useState<string | null>(null);
  const [asking, setAsking] = useState(false);
  const [reason, setReason] = useState('PATIENT_CONFLICT');
  const cancel = useAction<{ late: boolean }>({
    invalidate: [['visit', id], ['visits'], ['board'], ['slots']],
    onSuccess: (r) => {
      say(r.late ? 'Visit cancelled. It was close to the start, so the front desk has been told.' : 'Visit cancelled.');
      onClose();
    },
  });

  if (!detail.data) {
    return (
      <SidePanel title="Visit" onClose={onClose}>
        {detail.isError ? <ErrorNote error={detail.error} onRetry={() => detail.refetch()} /> : <Loading />}
      </SidePanel>
    );
  }
  const v = detail.data.visit;
  const papers = reports.of(v.id);
  const canChange = !staff && v.status === 'BOOKED' && new Date(v.startAt) > serverNow();

  return (
    <SidePanel title={whenIst(v.startAt)} onClose={onClose}>
      {v.openCase && (
        <Alert severity="warning" sx={{ mt: 3 }}>
          {staff ? 'The clinic cannot keep this time. Find the patient a new one under Front desk, To rebook.'
            : 'The clinic can no longer see you at this time. The front desk is finding a new one and will write to you.'}
        </Alert>
      )}
      <Facts rows={[
        ...(staff ? [['Patient', <Link key="p" component={RouterLink} to={`/admin/patients/${v.patientId}`}>{v.patientAlias}</Link>] as [string, ReactNode]] : []),
        ...(v.purpose ? [['Reason', v.purpose] as [string, string]] : []),
        ['Doctor', [v.doctorName, v.specialty].filter(Boolean).join(', ')],
        ['Where', v.location],
        ['Length', `${v.durationMinutes} minutes`],
        ['Reference', v.referenceCode + (staff ? `, ${bookedBy(v.bookingChannel)}` : '')],
        ['Status', <Status key="s" word={visitWord(v.status)} />],
        ...(staff && v.messageStatus ? [['WhatsApp', <Status key="m" word={messageWord(v.messageStatus)} />] as [string, ReactNode]] : []),
      ]} />

      {papers.length > 0 && (
        <Box sx={{ mb: 3.5 }}>
          <Typography variant="h3" sx={{ mb: 1.5 }}>Reports</Typography>
          <Stack direction="row" sx={{ gap: 1, flexWrap: 'wrap' }}><ReportChips reports={papers} about={`${shortDay(v.startAt)}, ${v.doctorName}`} canRemove={staff} /></Stack>
        </Box>
      )}

      {asking ? (
        <>
          <Typography variant="h3">Why are you cancelling?</Typography>
          <Choices label="Reason" value={reason} onChange={setReason} options={REASONS} />
          <Typography color="textSecondary" sx={{ my: 2.5 }}>Your time goes to someone else. This cannot be undone.</Typography>
          {cancel.isError && <Alert severity="error" sx={{ mb: 2 }}>{errorText(cancel.error)}</Alert>}
          <Stack direction="row" sx={{ gap: 1.5, flexWrap: 'wrap' }}>
            <Button variant="contained" color="error" disabled={cancel.isPending}
              onClick={() => cancel.mutate({ path: `/appointments/${v.id}/cancel`, json: { reasonCode: reason, version: v.version } })}>Cancel visit</Button>
            <Button variant="outlined" onClick={() => setAsking(false)}>Keep it</Button>
          </Stack>
        </>
      ) : (
        <>
          {staff && isActive(v.status) && !v.openCase && <VisitActions visit={{ ...v, patientName: v.patientAlias }} onCancelled={setVacancy} />}
          {staff && vacancy && <RefillTime vacancyId={vacancy} doctorName={v.doctorName} />}
          {canChange && (
            <Stack sx={{ gap: 1.5 }}>
              <Button variant="contained" component={RouterLink} to={`/find?doctorId=${v.doctorId}&moveFrom=${v.id}`}>Move to another time</Button>
              {v.earlierEntryId ? <Button variant="outlined" component={RouterLink} to="/waitlist">You asked for an earlier time</Button>
                : <Button variant="outlined" component={RouterLink} to={`/waitlist/new?doctorId=${v.doctorId}&originalVisitId=${v.id}`}>Tell me if an earlier time opens</Button>}
              <Button variant="text" color="error" sx={{ alignSelf: 'center' }} onClick={() => setAsking(true)}>Cancel this visit</Button>
            </Stack>
          )}
          {detail.data.timeline.length > 0 && <Typography variant="h3" sx={{ mt: 4, mb: 1.5 }}>What has happened so far</Typography>}
          <Box component="ol" sx={{ listStyle: 'none', m: 0, p: 0, display: 'grid', gap: 1.5 }}>
            {[...detail.data.timeline].reverse().map((t, i) => (
              <Box component="li" key={i}>
                {visitEvent(t.event, t.toStatus)}{t.reasonCode && `: ${reasonWord(t.reasonCode).toLowerCase()}`}
                <Typography variant="body2" color="textSecondary">{whenIst(t.at)}{t.actor && `, by ${t.actor}`}</Typography>
              </Box>
            ))}
          </Box>
        </>
      )}
    </SidePanel>
  );
}
