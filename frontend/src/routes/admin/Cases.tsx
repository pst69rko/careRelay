import { useState } from 'react';
import { Link as RouterLink, useSearchParams } from 'react-router';
import { useQuery } from '@tanstack/react-query';
import { Alert, Box, Button, Checkbox, Stack, Typography } from '@mui/material';
import { api } from '../../api/client';
import type { DisruptionCase, Suggestion } from '../../api/types';
import { useAction } from '../../api/useAction';
import { say } from '../../components/toast';
import { Choices, ConfirmPopup, Empty, ErrorNote, Loading, PageHeader, Pick, Popup, Row, Rows, Segmented, Status, errorText } from '../../components/ui';
import { shortWhen, dayAt } from '../../time/ist';
import { CONTACT, FOLLOW_UP, labelOf, reasonWord } from '../../words';
import { DeskTabs } from './DeskTabs';

/**
 * /admin/cases (F34-F36, P1 proposals): one row per visit the clinic could not keep. Rebook it, suggest times in bulk,
 * or cancel it with a recorded follow-up. Nothing closes silently.
 */
export function Cases() {
  const [params, setParams] = useSearchParams();
  const absenceId = params.get('absenceId');
  const [status, setStatus] = useState<'OPEN' | 'RESOLVED'>('OPEN');
  const cases = useQuery({
    queryKey: ['cases', status, absenceId],
    queryFn: () => api<{ items: DisruptionCase[]; counts: { open: number; moved: number; closed: number } }>(`/cases?status=${status}${absenceId ? `&absenceId=${absenceId}` : ''}`),
  });
  const update = useAction({ invalidate: [['cases']] });
  const suggest = useAction<Suggestion[]>();
  const resolve = useAction({ invalidate: [['cases'], ['board']], onSuccess: () => { setEnding(null); say('Visit cancelled and the follow-up saved.'); } });
  const [ending, setEnding] = useState<DisruptionCase | null>(null);
  const [followUp, setFollowUp] = useState('PATIENT_WILL_CALL');
  const counts = cases.data?.counts;
  const items = cases.data?.items ?? [];

  return (
    <>
      <PageHeader tight title="Front desk" actions={status === 'OPEN' && items.length > 0 && (
        <Button variant="contained" disabled={suggest.isPending} onClick={() => suggest.mutate({ path: '/cases/proposals/preview', json: {} })}>Suggest new times</Button>
      )} />
      <DeskTabs />
      <Stack direction="row" sx={{ alignItems: 'center', columnGap: 3, flexWrap: 'wrap' }}>
        <Segmented label="Visits to rebook" value={status} onChange={setStatus}
          options={[['OPEN', counts ? `${counts.open} open` : 'Open'], ['RESOLVED', counts ? `${counts.moved + counts.closed} resolved` : 'Resolved']]} />
        {absenceId && <Button variant="text" onClick={() => setParams({}, { replace: true })}>Show every absence</Button>}
      </Stack>
      {cases.isLoading && <Loading />}
      <ErrorNote error={cases.error ?? update.error ?? suggest.error} />
      {cases.data && items.length === 0 && <Empty title={status === 'OPEN' ? 'Every visit has a time' : 'Nothing here yet'} />}
      <Rows open label="Visits to rebook">
        {items.map((c) => (
          <Row key={c.id} sx={{ py: 3.5 }}>
            <Box sx={{ flex: '1 1 260px' }}>
              <Typography variant="h2" sx={{ fontSize: 25 }}>{c.patientAlias}</Typography>
              <Typography color="textSecondary" sx={{ mt: 0.5 }}>Was {dayAt(c.startAt)} with {c.doctorName}</Typography>
              <Typography variant="body2" color="textSecondary">{reasonWord(c.reasonCode)}, reference {c.referenceCode}</Typography>
            </Box>
            {c.proposalStartAt && <Status wrap word={[`Suggested ${shortWhen(c.proposalStartAt)}`, 'on']} />}
            {c.resolution && <Status wrap word={c.resolution === 'MOVED' ? [`Moved${c.resolvedStartAt ? ` to ${shortWhen(c.resolvedStartAt)}` : ''}`, 'on']
              : [`Cancelled${c.followUpOutcome ? `, ${labelOf(FOLLOW_UP, c.followUpOutcome).toLowerCase()}` : ''}`, 'quiet']} />}
            {c.status === 'OPEN' && <>
              <Box sx={{ width: 150 }}>
                <Pick bare label="Contact" value={c.contactStatus} options={CONTACT}
                  onChange={(v) => update.mutate({ path: `/cases/${c.id}`, method: 'PATCH', json: { contactStatus: v, version: c.version } })} />
              </Box>
              <Stack direction="row" sx={{ columnGap: 2.5, alignItems: 'center' }}>
                <Button variant="outlined" size="small" component={RouterLink} to={`/find?doctorId=${c.doctorId}&moveFrom=${c.visitId}&caseId=${c.id}&patientId=${c.patientId}`}>Rebook</Button>
                <Button variant="text" color="error" onClick={() => { resolve.reset(); setFollowUp('PATIENT_WILL_CALL'); setEnding(c); }}>Cancel visit</Button>
              </Stack>
            </>}
          </Row>
        ))}
      </Rows>
      {suggest.data && <Suggestions list={suggest.data} onClose={() => suggest.reset()} />}
      {ending && (
        <ConfirmPopup title={`Cancel ${ending.patientAlias}'s visit?`} confirmLabel="Cancel visit" keepLabel="Keep it open" busy={resolve.isPending} onClose={() => setEnding(null)}
          onConfirm={() => resolve.mutate({ path: `/cases/${ending.id}/resolve`, json: { resolution: 'CANCELLED_PROVIDER', followUpOutcome: followUp, version: ending.version } })}>
          <Typography color="textSecondary" sx={{ mb: 2 }}>The patient is told the clinic cancelled. What happens next?</Typography>
          <Choices label="What happens next" value={followUp} onChange={setFollowUp} options={FOLLOW_UP} />
          {resolve.isError && <Alert severity="error" sx={{ mt: 2 }}>{errorText(resolve.error)}</Alert>}
        </ConfirmPopup>
      )}
    </>
  );
}

function Suggestions({ list, onClose }: { list: Suggestion[]; onClose: () => void }) {
  const [off, setOff] = useState<Record<string, boolean>>({});
  const send = useAction<{ caseId: string; proposalId: string | null; error: string | null }[]>({ invalidate: [['cases'], ['board'], ['slots']] });
  const chosen = list.filter((s) => s.slotId && !off[s.caseId]);
  const failed = send.data?.filter((r) => r.error) ?? [];
  const submit = () => send.mutate({ path: '/cases/proposals', json: { items: chosen.map((s) => ({ caseId: s.caseId, slotId: s.slotId })) } }, {
    onSuccess: (r) => { if (r.every((x) => !x.error)) { say('Sent. Each patient can accept on WhatsApp or in the app.'); onClose(); } },
  });
  return (
    <Popup title="Suggested new times" onClose={onClose} width={640}>
      <Typography color="textSecondary" sx={{ mt: 1.5, mb: 2 }}>
        {list.length === 0 ? 'Every open visit already has a suggestion.' : 'The earliest free time for each patient. Each one is held for 24 hours while they decide.'}
      </Typography>
      <Rows label="Suggested times">
        {list.map((s) => (
          <Row key={s.caseId} sx={{ py: 0.75, columnGap: 1.5, flexWrap: 'nowrap' }}>
            <Checkbox disabled={!s.slotId} checked={!!s.slotId && !off[s.caseId]} onChange={(_, v) => setOff({ ...off, [s.caseId]: !v })}
              slotProps={{ input: { 'aria-label': `Suggest a time to ${s.patientAlias}` } }} sx={{ ml: -1.25 }} />
            <Box sx={{ flex: 1 }}>{s.patientAlias}<Typography variant="body2" color="textSecondary">Was {shortWhen(s.originalStartAt)}</Typography></Box>
            <Box sx={{ textAlign: 'right', color: s.slotId ? 'text.primary' : 'text.secondary' }}>{s.proposedStartAt ? shortWhen(s.proposedStartAt) : 'No free time found'}</Box>
          </Row>
        ))}
      </Rows>
      {send.isError && <Alert severity="error" sx={{ mt: 2 }}>{errorText(send.error)}</Alert>}
      {failed.length > 0 && <Alert severity="warning" sx={{ mt: 2 }}>Sent {send.data!.length - failed.length}. {failed.map((r) => r.error).join(' ')}</Alert>}
      {list.length > 0 && <Button variant="contained" fullWidth sx={{ mt: 3.5 }} disabled={chosen.length === 0 || send.isPending || send.isSuccess} onClick={submit}>
        Send {chosen.length} {chosen.length === 1 ? 'suggestion' : 'suggestions'}</Button>}
    </Popup>
  );
}
