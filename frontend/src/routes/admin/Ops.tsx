import { useQuery } from '@tanstack/react-query';
import { Alert, Button, Paper, Stack, Table, TableBody, TableCell, TableHead, TableRow, Typography } from '@mui/material';
import { api, ApiError } from '../../api/client';
import type { DemoClock, Ops as OpsData } from '../../api/types';
import { useAction } from '../../api/useAction';
import { ErrorNote, Loading, PageHeader, Stat, StatusChip, humanize } from '../../components/ui';
import { whenIst } from '../../time/ist';

/** /admin/ops (F40, F42): worker backlog, failures with manual retry, pause/resume, and the demo clock. */
export function Ops() {
  const ops = useQuery({ queryKey: ['ops'], queryFn: () => api<OpsData>('/admin/ops'), refetchInterval: 5000 });
  const clock = useQuery({
    queryKey: ['demoClock'],
    queryFn: async () => {
      try { return await api<DemoClock>('/demo/clock'); } catch (e) { if (e instanceof ApiError && e.status === 404) return null; throw e; }
    },
  });
  const act = useAction({ invalidate: [['ops'], ['demoClock']] });
  const o = ops.data;
  return (
    <>
      <PageHeader title="Operations" intro="Background jobs deliver messages and run recovery. Failed jobs alert staff and can be retried here." />
      {ops.isLoading && <Loading />}
      <ErrorNote error={ops.error ?? act.error} />
      {o && (
        <>
          <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap', mb: 3 }}>
            {Object.entries(o.jobsByStatus).map(([k, v]) => <Stat key={k} label={`Jobs ${humanize(k)}`} value={v} />)}
            <Stat label="Oldest overdue" value={o.oldestOverdueSeconds == null ? 'none' : `${o.oldestOverdueSeconds}s`} />
            <Stat label="Expired holds awaiting cleanup" value={o.expiredHoldsAwaitingCleanup} />
          </Stack>
          <Paper sx={{ p: 2.5, mb: 3 }}>
            <Stack direction="row" sx={{ gap: 2, alignItems: 'center', flexWrap: 'wrap' }}>
              <Typography sx={{ fontWeight: 700 }}>Worker {o.workerPaused ? 'paused' : 'running'}</Typography>
              <Button variant="outlined" onClick={() => act.mutate({ path: '/admin/ops/worker', json: { paused: !o.workerPaused } })}>
                {o.workerPaused ? 'Resume' : 'Pause (restart drill)'}
              </Button>
              <Typography variant="body2" color="text.secondary">Sandbox email {o.emailEnabled ? 'on (.test addresses only)' : 'off'}</Typography>
            </Stack>
          </Paper>
          {clock.data && (
            <Paper sx={{ p: 2.5, mb: 3 }}>
              <Typography variant="h2">Demo clock</Typography>
              <Typography sx={{ my: 1 }}>Now {whenIst(clock.data.now)} (offset {Math.round(clock.data.offsetSeconds / 60)} min)</Typography>
              {clock.data.adjustable ? (
                <Stack direction="row" sx={{ gap: 1, flexWrap: 'wrap' }}>
                  {[1, 5, 10, 60].map((m) => (
                    <Button key={m} variant="outlined" onClick={() => act.mutate({ path: '/demo/clock', json: { advanceMinutes: m } })}>+{m} min</Button>
                  ))}
                  <Button onClick={() => act.mutate({ path: '/demo/clock', json: { reset: true } })}>Back to real time</Button>
                  <Button color="error" onClick={() => act.mutate({ path: '/demo/reset' })}>Reset demo data</Button>
                </Stack>
              ) : <Alert severity="info">Clock controls are off in this profile.</Alert>}
            </Paper>
          )}
          <Typography variant="h2" sx={{ mb: 1 }}>Failed jobs</Typography>
          <JobTable jobs={o.failed} onRetry={(id) => act.mutate({ path: `/admin/jobs/${id}/retry` })} />
          <Typography variant="h2" sx={{ mt: 3, mb: 1 }}>Recent jobs</Typography>
          <JobTable jobs={o.recent} />
        </>
      )}
    </>
  );
}

function JobTable({ jobs, onRetry }: { jobs: OpsData['recent']; onRetry?: (id: string) => void }) {
  return (
    <Paper>
      <Table size="small">
        <TableHead><TableRow><TableCell>Type</TableCell><TableCell>Status</TableCell><TableCell>Attempts</TableCell>
          <TableCell>Next attempt</TableCell><TableCell>Error</TableCell>{onRetry && <TableCell />}</TableRow></TableHead>
        <TableBody>
          {jobs.length === 0 && <TableRow><TableCell colSpan={6}>None.</TableCell></TableRow>}
          {jobs.map((j) => (
            <TableRow key={j.id}>
              <TableCell>{humanize(j.eventType)}</TableCell><TableCell><StatusChip status={j.status} /></TableCell>
              <TableCell>{j.attempts}</TableCell><TableCell>{whenIst(j.nextAttemptAt)}</TableCell>
              <TableCell sx={{ maxWidth: 320, overflow: 'hidden', textOverflow: 'ellipsis' }}>{j.lastError}</TableCell>
              {onRetry && <TableCell><Button size="small" onClick={() => onRetry(j.id)}>Retry</Button></TableCell>}
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </Paper>
  );
}
