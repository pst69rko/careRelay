import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Link as RouterLink, useNavigate, useParams, useSearchParams } from 'react-router';
import {
  Alert, Box, Button, FormControlLabel, Paper, Radio, RadioGroup, Stack, Typography,
} from '@mui/material';
import { api } from '../../api/client';
import type { VisitDetail as Detail } from '../../api/types';
import { useAction } from '../../api/useAction';
import { useMe } from '../../auth/useMe';
import { ConfirmDialog, ErrorNote, Loading, PageHeader, StatusChip, errorText, humanize } from '../../components/ui';
import { slotLabel, whenIst } from '../../time/ist';
import { tokens } from '../../theme';

const REASONS = [
  ['PATIENT_UNWELL', 'I am unwell'],
  ['PATIENT_CONFLICT', 'Something else came up'],
  ['PATIENT_OTHER', 'Other reason'],
] as const;

/** /visits/:id (F19-F21): details, move, cancel, ask for an earlier time, and the visit's history. */
export function VisitDetail() {
  const { id } = useParams();
  const [params] = useSearchParams();
  const navigate = useNavigate();
  const { data: me } = useMe();
  const detail = useQuery({ queryKey: ['visit', id], queryFn: () => api<Detail>(`/appointments/${id}`) });
  const [cancelOpen, setCancelOpen] = useState(false);
  const [reason, setReason] = useState<string>('PATIENT_CONFLICT');
  const cancel = useAction<{ late: boolean }>({
    invalidate: [['visit', id], ['visits']],
    onSuccess: () => setCancelOpen(false),
  });

  if (detail.isLoading) return <Loading />;
  if (detail.isError || !detail.data) return <ErrorNote error={detail.error} onRetry={() => detail.refetch()} />;
  const v = detail.data.visit;
  const upcoming = v.status === 'BOOKED' && new Date(v.startAt).getTime() > Date.now() - 1;

  return (
    <>
      <PageHeader title="Visit details" actions={me?.role === 'ADMIN'
        ? <Button component={RouterLink} to="/admin/board">Front desk</Button>
        : <Button component={RouterLink} to="/visits">All visits</Button>} />
      {params.get('booked') && v.status === 'BOOKED' && (
        <Alert severity="success" sx={{ mb: 2 }}>
          Booked{me?.role === 'ADMIN' ? ` for ${v.patientAlias}` : ''}. The reference is <b>{v.referenceCode}</b>. A confirmation is in the patient's inbox.
        </Alert>
      )}
      {cancel.isSuccess && (
        <Alert severity="info" sx={{ mb: 2 }}>
          Your visit is cancelled. {cancel.data?.late ? 'It was close to the start time, so reception has been told.'
            : 'The time will be offered to someone on the waiting list.'}
        </Alert>
      )}
      {v.openCase && (
        <Alert severity="warning" sx={{ mb: 2 }}>
          The clinic can no longer see you at this time. Reception will contact you, or check your inbox for a
          proposed new time.
        </Alert>
      )}
      <Paper sx={{ p: 3 }}>
        <Stack direction="row" sx={{ justifyContent: 'space-between', flexWrap: 'wrap', gap: 2 }}>
          <Box>
            <Typography sx={{ fontSize: 26, fontWeight: 800, color: tokens.brand }}>{slotLabel(v.startAt, v.endAt)}</Typography>
            <Typography color="text.secondary">{v.doctorName} · {v.specialty} · {v.location} · {v.durationMinutes} min</Typography>
            <Typography variant="body2" sx={{ mt: 1 }}>Reference <b>{v.referenceCode}</b></Typography>
          </Box>
          <StatusChip status={v.status} />
        </Stack>
        {upcoming && (
          <Stack direction="row" sx={{ mt: 3, gap: 1.5, flexWrap: 'wrap' }}>
            <Button variant="contained" onClick={() => navigate(`/find?doctorId=${v.doctorId}&moveFrom=${v.id}`)}>
              Move to another time
            </Button>
            {!v.earlierEntryId ? (
              <Button variant="outlined" component={RouterLink}
                to={`/waitlist/new?doctorId=${v.doctorId}&originalVisitId=${v.id}`}>
                Tell me if an earlier time opens
              </Button>
            ) : (
              <Button variant="outlined" component={RouterLink} to="/waitlist">Earlier-time request active</Button>
            )}
            <Button color="error" variant="outlined" onClick={() => setCancelOpen(true)}>Cancel visit</Button>
          </Stack>
        )}
      </Paper>

      <Typography variant="h2" sx={{ mt: 4, mb: 1.5 }}>History</Typography>
      <Paper component="ol" sx={{ p: 2.5, m: 0, listStyle: 'none' }}>
        {detail.data.timeline.map((t, i) => (
          <Box component="li" key={i} sx={{ display: 'flex', gap: 2, py: 0.75, borderBottom: `1px solid ${tokens.line}` }}>
            <Typography variant="body2" color="text.secondary" sx={{ minWidth: 190 }}>{whenIst(t.at)}</Typography>
            <Typography variant="body2">
              {humanize(t.event)}
              {t.toStatus && ` → ${humanize(t.toStatus)}`}
              {t.reasonCode && ` (${humanize(t.reasonCode)})`}
              {t.actor && <span style={{ color: tokens.ink2 }}> · by {t.actor}</span>}
            </Typography>
          </Box>
        ))}
      </Paper>

      <ConfirmDialog open={cancelOpen} title="Cancel this visit?" confirmLabel="Cancel visit" danger
        busy={cancel.isPending} onClose={() => setCancelOpen(false)}
        onConfirm={() => cancel.mutate({ path: `/appointments/${v.id}/cancel`, json: { reasonCode: reason, version: v.version } })}>
        <Typography sx={{ mb: 1 }}>{slotLabel(v.startAt, v.endAt)} with {v.doctorName}. Why are you cancelling?</Typography>
        <RadioGroup value={reason} onChange={(e) => setReason(e.target.value)}>
          {REASONS.map(([code, label]) => <FormControlLabel key={code} value={code} control={<Radio />} label={label} />)}
        </RadioGroup>
        {cancel.isError && <Alert severity="error">{errorText(cancel.error)}</Alert>}
      </ConfirmDialog>
    </>
  );
}
