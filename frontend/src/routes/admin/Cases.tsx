import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useNavigate } from 'react-router';
import {
  Alert, Box, Button, Checkbox, MenuItem, Paper, Stack, Tab, Tabs, Table, TableBody, TableCell, TableHead, TableRow,
  TextField, Typography,
} from '@mui/material';
import { api } from '../../api/client';
import type { DisruptionCase, Suggestion } from '../../api/types';
import { useAction } from '../../api/useAction';
import { ConfirmDialog, Empty, ErrorNote, Loading, PageHeader, Stat, StatusChip, errorText, humanize } from '../../components/ui';
import { slotLabel, whenIst } from '../../time/ist';

const CONTACT = ['NOT_CONTACTED', 'ATTEMPTED', 'REACHED'];
const FOLLOW_UP = ['PATIENT_WILL_CALL', 'REFERRED_OTHER_DOCTOR', 'NO_FURTHER_ACTION', 'PATIENT_UNREACHABLE'];

/**
 * /admin/cases (F34-F36, P1 proposals): one case per visit the clinic had to drop. Rebook (a move that keeps the
 * reference), propose a time in bulk, or cancel with a recorded follow-up. Nothing closes silently.
 */
export function Cases() {
  const [status, setStatus] = useState('OPEN');
  const navigate = useNavigate();
  const cases = useQuery({
    queryKey: ['cases', status],
    queryFn: () => api<{ items: DisruptionCase[]; counts: { open: number; moved: number; closed: number } }>(`/cases?status=${status}`),
  });
  const update = useAction({ invalidate: [['cases']] });
  const resolve = useAction({ invalidate: [['cases'], ['board']], onSuccess: () => setCancelCase(null) });
  const suggest = useAction<Suggestion[]>();
  const send = useAction<{ caseId: string; proposalId: string | null; error: string | null }[]>({ invalidate: [['cases']] });
  const [picked, setPicked] = useState<Record<string, boolean>>({});
  const [cancelCase, setCancelCase] = useState<DisruptionCase | null>(null);
  const [followUp, setFollowUp] = useState('PATIENT_WILL_CALL');

  return (
    <>
      <PageHeader title="Disruption cases" intro="Visits the clinic could not keep. Each one needs a new time or a recorded decision."
        actions={status === 'OPEN' && <Button variant="outlined" onClick={() => suggest.mutate({ path: '/cases/proposals/preview', json: {} })}>
          Suggest replacement times</Button>} />
      {cases.data && (
        <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap' }}>
          <Stat label="Open" value={cases.data.counts.open} />
          <Stat label="Moved" value={cases.data.counts.moved} />
          <Stat label="Closed" value={cases.data.counts.closed} />
        </Stack>
      )}
      {suggest.data && (
        <Paper sx={{ p: 2.5, mb: 3 }}>
          <Typography variant="h2">Proposals to send</Typography>
          <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>
            Each proposal reserves the time for the patient for 24 hours. Untick any you want to handle by phone.
          </Typography>
          <Table size="small">
            <TableHead><TableRow><TableCell /><TableCell>Patient</TableCell><TableCell>Was</TableCell><TableCell>Proposed</TableCell></TableRow></TableHead>
            <TableBody>
              {suggest.data.map((s) => (
                <TableRow key={s.caseId}>
                  <TableCell><Checkbox disabled={!s.slotId} checked={!!s.slotId && picked[s.caseId] !== false}
                    onChange={(_, v) => setPicked({ ...picked, [s.caseId]: v })} /></TableCell>
                  <TableCell>{s.patientAlias}</TableCell>
                  <TableCell>{whenIst(s.originalStartAt)}</TableCell>
                  <TableCell>{s.proposedStartAt ? slotLabel(s.proposedStartAt, s.proposedEndAt!) : s.note ?? 'No free time found'}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
          <Button sx={{ mt: 2 }} variant="contained" disabled={send.isPending}
            onClick={() => send.mutate({ path: '/cases/proposals', json: { items: suggest.data!
              .filter((s) => s.slotId && picked[s.caseId] !== false).map((s) => ({ caseId: s.caseId, slotId: s.slotId })) } })}>
            Send proposals
          </Button>
          {send.data && (
            <Alert severity={send.data.some((r) => r.error) ? 'warning' : 'success'} sx={{ mt: 2 }}>
              Sent {send.data.filter((r) => r.proposalId).length}.
              {send.data.filter((r) => r.error).map((r) => ` ${r.error}`).join(' ')}
            </Alert>
          )}
        </Paper>
      )}
      <Tabs value={status} onChange={(_, v) => setStatus(v)} sx={{ mb: 2 }}>
        <Tab value="OPEN" label="Open" /><Tab value="RESOLVED" label="Resolved" />
      </Tabs>
      {cases.isLoading && <Loading />}
      <ErrorNote error={cases.error ?? update.error ?? suggest.error} />
      {cases.data?.items.length === 0 && <Empty title={status === 'OPEN' ? 'No open cases' : 'No resolved cases'} />}
      <Stack sx={{ gap: 1.5 }}>
        {cases.data?.items.map((c) => (
          <Paper key={c.id} sx={{ p: 2.5 }}>
            <Stack direction="row" sx={{ justifyContent: 'space-between', flexWrap: 'wrap', gap: 2 }}>
              <Box>
                <Typography sx={{ fontWeight: 800 }}>{c.patientAlias} · {c.referenceCode}</Typography>
                <Typography variant="body2" color="text.secondary">
                  Was {slotLabel(c.startAt, c.endAt)} with {c.doctorName} · {humanize(c.reasonCode)}
                </Typography>
                {c.proposalStartAt && (
                  <Typography variant="body2">Proposed {whenIst(c.proposalStartAt)}, reply by {whenIst(c.proposalExpiresAt!)}</Typography>
                )}
                {c.resolution && <Typography variant="body2">Resolved: {humanize(c.resolution)}{c.resolvedStartAt && ` to ${whenIst(c.resolvedStartAt)}`}{c.followUpOutcome && ` · ${humanize(c.followUpOutcome)}`}</Typography>}
              </Box>
              <StatusChip status={c.status} />
            </Stack>
            {c.status === 'OPEN' && (
              <Stack direction="row" sx={{ mt: 2, gap: 1.5, flexWrap: 'wrap', alignItems: 'center' }}>
                <TextField select size="small" label="Contact" value={c.contactStatus} sx={{ minWidth: 170 }}
                  onChange={(e) => update.mutate({ path: `/cases/${c.id}`, method: 'PATCH', json: { contactStatus: e.target.value, version: c.version } })}>
                  {CONTACT.map((x) => <MenuItem key={x} value={x}>{humanize(x)}</MenuItem>)}
                </TextField>
                <Button variant="contained"
                  onClick={() => navigate(`/find?doctorId=${c.doctorId}&moveFrom=${c.visitId}&caseId=${c.id}&patientId=${c.patientId}`)}>
                  Rebook
                </Button>
                <Button color="error" onClick={() => setCancelCase(c)}>Cancel with follow-up</Button>
              </Stack>
            )}
          </Paper>
        ))}
      </Stack>
      <ConfirmDialog open={!!cancelCase} title="Cancel this visit for the clinic?" confirmLabel="Cancel visit" danger
        busy={resolve.isPending} onClose={() => setCancelCase(null)}
        onConfirm={() => cancelCase && resolve.mutate({ path: `/cases/${cancelCase.id}/resolve`,
          json: { resolution: 'CANCELLED_PROVIDER', followUpOutcome: followUp, version: cancelCase.version } })}>
        <TextField select fullWidth label="What happens next" value={followUp} onChange={(e) => setFollowUp(e.target.value)} sx={{ mt: 1 }}>
          {FOLLOW_UP.map((x) => <MenuItem key={x} value={x}>{humanize(x)}</MenuItem>)}
        </TextField>
        {resolve.isError && <Alert severity="error" sx={{ mt: 1 }}>{errorText(resolve.error)}</Alert>}
      </ConfirmDialog>
    </>
  );
}
