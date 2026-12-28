import { useState, type ReactNode } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { Box, Button, Stack, Table, TableBody, TableCell, TableHead, TableRow, Typography } from '@mui/material';
import { api, ApiError } from '../../api/client';
import type { DemoClock, Ops as OpsData } from '../../api/types';
import { useAction } from '../../api/useAction';
import { say } from '../../components/toast';
import { ConfirmPopup, ErrorNote, Loading, PageHeader, SectionTabs, Status, TableBox, display } from '../../components/ui';
import { dayLabel, shortWhen, timeIst } from '../../time/ist';
import { humanize, jobWord } from '../../words';
import { SETTINGS_TABS } from './ClinicSetup';

const plural = (n: number, one: string, many = one + 's') => `${n.toLocaleString('en-IN')} ${n === 1 ? one : many}`;

function summary(o: OpsData): string {
  const n = (k: string) => o.jobsByStatus[k] ?? 0;
  return [
    `Background work sends messages and finds people for freed times. ${plural(n('PENDING'), 'job is', 'jobs are')} waiting, ${n('CLAIMED')} running and ${n('DONE').toLocaleString('en-IN')} done.`,
    o.oldestOverdueSeconds == null ? 'Nothing is overdue.' : `The oldest is ${plural(o.oldestOverdueSeconds, 'second')} late.`,
    o.expiredHoldsAwaitingCleanup > 0 && `${plural(o.expiredHoldsAwaitingCleanup, 'ended hold is', 'ended holds are')} waiting to be cleared.`,
  ].filter(Boolean).join(' ');
}

/** /admin/ops (F40, F42): is the background work healthy, what failed, and the demo clock and data. */
export function Ops() {
  const qc = useQueryClient();
  const ops = useQuery({ queryKey: ['ops'], queryFn: () => api<OpsData>('/admin/ops'), refetchInterval: 5000 });
  const clock = useQuery({
    queryKey: ['demoClock'],
    queryFn: async () => {
      try { return await api<DemoClock>('/demo/clock'); } catch (e) { if (e instanceof ApiError && e.status === 404) return null; throw e; }
    },
  });
  const act = useAction({ invalidate: [['ops'], ['demoClock']] });
  // the clock and the reset change what every screen shows, so nothing cached is still right
  const all = useAction({ onSuccess: () => { qc.invalidateQueries(); } });
  const [sure, setSure] = useState(false);
  const o = ops.data;
  const c = clock.data;

  return (
    <>
      <PageHeader tight title="Settings" />
      <SectionTabs items={SETTINGS_TABS} />
      {ops.isLoading && <Loading />}
      <ErrorNote error={ops.error ?? act.error ?? all.error} />
      {o && (
        <>
          <Box sx={{ display: 'flex', flexWrap: 'wrap', gap: '20px 48px', alignItems: 'flex-end', justifyContent: 'space-between' }}>
            <Box>
              <Typography variant="h2" sx={{ fontSize: 36 }}>{o.workerPaused ? 'Paused' : o.failed.length ? 'Running, with something to fix' : 'Everything is running'}</Typography>
              <Typography color="textSecondary" sx={{ mt: 1.5, maxWidth: '62ch', fontSize: 17 }}>{summary(o)}</Typography>
            </Box>
            <Button variant="outlined" disabled={act.isPending} onClick={() => act.mutate({ path: '/admin/ops/worker', json: { paused: !o.workerPaused } })}>
              {o.workerPaused ? 'Resume' : 'Pause background work'}</Button>
          </Box>
          <Section title="Needs attention">
            {o.failed.length === 0 ? <Typography color="textSecondary">Every job has gone through.</Typography> : (
              <TableBox>
                <Table>
                  <TableHead><TableRow>{['Job', 'Tries', 'What went wrong', 'Since'].map((h) => <TableCell key={h}>{h}</TableCell>)}<TableCell><span /></TableCell></TableRow></TableHead>
                  <TableBody>
                    {o.failed.map((j) => (
                      <TableRow key={j.id}>
                        <TableCell component="th" scope="row" sx={{ fontWeight: 500 }}>{humanize(j.eventType)}</TableCell>
                        <TableCell>{j.attempts}</TableCell>
                        <TableCell sx={{ maxWidth: 320, overflowWrap: 'anywhere' }}>{j.lastError}</TableCell>
                        <TableCell>{shortWhen(j.createdAt)}</TableCell>
                        <TableCell><Button variant="outlined" size="small" disabled={act.isPending}
                          onClick={() => act.mutate({ path: `/admin/jobs/${j.id}/retry` }, { onSuccess: () => say('Trying again.') })}>Try again</Button></TableCell>
                      </TableRow>
                    ))}
                  </TableBody>
                </Table>
              </TableBox>
            )}
          </Section>
          <Section title="Latest jobs">
            {o.recent.length === 0 ? <Typography color="textSecondary">No jobs yet.</Typography> : (
              <TableBox minWidth={620}>
                <Table>
                  <TableHead><TableRow>{['Job', 'State', 'Tries', 'When'].map((h) => <TableCell key={h}>{h}</TableCell>)}</TableRow></TableHead>
                  <TableBody>
                    {o.recent.slice(0, 10).map((j) => (
                      <TableRow key={j.id}>
                        <TableCell component="th" scope="row" sx={{ fontWeight: 500 }}>{humanize(j.eventType)}</TableCell>
                        <TableCell><Status word={jobWord(j.status)} /></TableCell><TableCell>{j.attempts}</TableCell><TableCell>{shortWhen(j.nextAttemptAt)}</TableCell>
                      </TableRow>
                    ))}
                  </TableBody>
                </Table>
              </TableBox>
            )}
          </Section>
          {c && (
            <Box sx={{ display: 'grid', gridTemplateColumns: { xs: 'minmax(0, 1fr)', md: '1fr 1fr' }, gap: '56px 72px', mt: 9 }}>
              <Box component="section">
                <Typography variant="h2">Demo clock</Typography>
                <Typography component="p" sx={{ ...display, fontSize: 72, mt: 2 }}>{timeIst(c.now)}</Typography>
                <Typography color="textSecondary" sx={{ mt: 1, mb: 2.5 }}>{dayLabel(c.now)}{c.offsetSeconds !== 0 && ', moved from real time'}</Typography>
                {c.adjustable ? <>
                  <Stack direction="row" sx={{ gap: 1.5, flexWrap: 'wrap' }}>
                    {[1, 5, 10, 60].map((m) => (
                      <Button key={m} variant="outlined" size="small" disabled={all.isPending} onClick={() => all.mutate({ path: '/demo/clock', json: { advanceMinutes: m } })}>{m === 60 ? '+1 hour' : `+${m} min`}</Button>
                    ))}
                  </Stack>
                  <Button variant="text" sx={{ mt: 1 }} onClick={() => all.mutate({ path: '/demo/clock', json: { reset: true } })}>Back to real time</Button>
                </> : <Typography color="textSecondary">The clock cannot be moved here.</Typography>}
              </Box>
              <Box component="section">
                <Typography variant="h2">Demo data</Typography>
                <Typography color="textSecondary" sx={{ my: 2 }}>
                  Put every patient, visit and list back to the starting point. Test email is {o.emailEnabled ? 'on, and only sends to .test addresses' : 'off; when on, it only sends to .test addresses'}.
                </Typography>
                {c.adjustable && <Button variant="text" color="error" onClick={() => setSure(true)}>Reset demo data</Button>}
              </Box>
            </Box>
          )}
        </>
      )}
      {sure && (
        <ConfirmPopup title="Reset demo data?" confirmLabel="Reset demo data" keepLabel="Keep it" busy={all.isPending} onClose={() => setSure(false)}
          onConfirm={() => all.mutate({ path: '/demo/reset' }, { onSuccess: () => { setSure(false); say('Demo data is back to the start.'); }, onError: () => setSure(false) })}>
          <Typography color="textSecondary">Everything added since the start is removed. This cannot be undone.</Typography>
        </ConfirmPopup>
      )}
    </>
  );
}

function Section({ title, children }: { title: string; children: ReactNode }) {
  return <Box component="section" sx={{ mt: 8 }}><Typography variant="h2" sx={{ mb: 3 }}>{title}</Typography>{children}</Box>;
}
