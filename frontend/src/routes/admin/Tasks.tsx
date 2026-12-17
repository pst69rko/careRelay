import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Link as RouterLink } from 'react-router';
import { Box, Button, MenuItem, Paper, Stack, Tab, Tabs, TextField, Typography } from '@mui/material';
import { api } from '../../api/client';
import type { CallTask } from '../../api/types';
import { useAction } from '../../api/useAction';
import { Countdown, Empty, ErrorNote, Loading, PageHeader, StatusChip, errorText, humanize } from '../../components/ui';
import { whenIst } from '../../time/ist';

const CALL_OUTCOMES = ['REACHED_ACCEPTED', 'REACHED_DECLINED', 'NO_ANSWER', 'LEFT_MESSAGE', 'WRONG_NUMBER'];

/** /admin/tasks (F29, F30): phone offers to make before their deadline, late-cancel alerts, overdue reviews. */
export function Tasks() {
  const [status, setStatus] = useState('OPEN');
  const tasks = useQuery({ queryKey: ['tasks', status], queryFn: () => api<{ items: CallTask[] }>(`/admin/tasks?status=${status}`) });
  const record = useAction({ invalidate: [['tasks'], ['board']] });
  const [outcome, setOutcome] = useState<Record<string, string>>({});
  return (
    <>
      <PageHeader title="Call tasks" intro="Phone offers have the same hard deadline as inbox offers. Record each attempt; a yes books the time at once." />
      <Tabs value={status} onChange={(_, v) => setStatus(v)} sx={{ mb: 2 }}>
        <Tab value="OPEN" label="Open" /><Tab value="DONE" label="Done" /><Tab value="EXPIRED" label="Expired" />
      </Tabs>
      {tasks.isLoading && <Loading />}
      <ErrorNote error={tasks.error ?? record.error} />
      {tasks.data?.items.length === 0 && <Empty title="Nothing to do here" />}
      <Stack sx={{ gap: 1.5 }}>
        {tasks.data?.items.map((t) => (
          <Paper key={t.id} sx={{ p: 2.5 }}>
            <Stack direction="row" sx={{ justifyContent: 'space-between', gap: 2, flexWrap: 'wrap' }}>
              <Box>
                <Typography sx={{ fontWeight: 800 }}>{humanize(t.kind)} · {t.patientAlias ?? 'staff'}</Typography>
                <Typography variant="body2" color="text.secondary">
                  {t.slotStart && `Time ${whenIst(t.slotStart)} with ${t.doctorName}`}
                  {t.entryType && ` · ${humanize(t.entryType)} entry`} · attempts {t.attempts}
                  {t.outcome && ` · last outcome ${humanize(t.outcome)}`}
                </Typography>
              </Box>
              <Stack direction="row" sx={{ gap: 1, alignItems: 'center' }}>
                {t.kind === 'OFFER_CALL' && t.status === 'OPEN' && t.dueAt && <Countdown until={t.dueAt} label="Offer ends" />}
                <StatusChip status={t.status} />
              </Stack>
            </Stack>
            {t.status === 'OPEN' && (
              <Stack direction="row" sx={{ mt: 2, gap: 1, flexWrap: 'wrap', alignItems: 'center' }}>
                {t.kind === 'OFFER_CALL' ? (
                  <>
                    <TextField select size="small" label="Call outcome" value={outcome[t.id] ?? ''} sx={{ minWidth: 220 }}
                      onChange={(e) => setOutcome({ ...outcome, [t.id]: e.target.value })}>
                      {CALL_OUTCOMES.map((o) => <MenuItem key={o} value={o}>{humanize(o)}</MenuItem>)}
                    </TextField>
                    <Button variant="contained" disabled={!outcome[t.id] || record.isPending}
                      onClick={() => record.mutate({ path: `/admin/tasks/${t.id}/outcome`, json: { outcome: outcome[t.id] } })}>
                      Record
                    </Button>
                  </>
                ) : (
                  <Button variant="contained" onClick={() => record.mutate({ path: `/admin/tasks/${t.id}/outcome`, json: { outcome: 'ACKNOWLEDGED' } })}>
                    Acknowledge
                  </Button>
                )}
                {t.kind === 'REVIEW_OVERDUE' && <Button component={RouterLink} to="/admin/vacancies">Review queue</Button>}
              </Stack>
            )}
          </Paper>
        ))}
      </Stack>
      {record.isError && <Typography color="error">{errorText(record.error)}</Typography>}
    </>
  );
}
