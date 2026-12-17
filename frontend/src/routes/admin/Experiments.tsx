import { useQuery } from '@tanstack/react-query';
import { Alert, Box, Button, Paper, Stack, Table, TableBody, TableCell, TableHead, TableRow, Typography } from '@mui/material';
import { api } from '../../api/client';
import type { Experiment } from '../../api/types';
import { useAction } from '../../api/useAction';
import { ErrorNote, Loading, PageHeader, errorText } from '../../components/ui';
import { whenIst } from '../../time/ist';
import { tokens } from '../../theme';

const LABEL: Record<string, string> = {
  PUBLIC_ONLY: 'Public release only',
  OFFER_5M: 'Waiting list, 5-minute offers',
  OFFER_15M: 'Waiting list, 15-minute offers',
};

/** /admin/experiments (F46, P1): replay 30 synthetic days under three policies and ten seeds. */
export function Experiments() {
  const list = useQuery({ queryKey: ['experiments'], queryFn: () => api<Experiment[]>('/admin/experiments') });
  const run = useAction<Experiment>({ invalidate: [['experiments']] });
  const latest = run.data ?? list.data?.[0];
  return (
    <>
      <PageHeader title="Policy simulation"
        intro="Synthetic data only. The same cancellations are replayed under each policy with the real recovery engine, for ten random seeds."
        actions={<Button variant="contained" disabled={run.isPending} onClick={() => run.mutate({ path: '/admin/experiments', json: {} })}>
          {run.isPending ? 'Running...' : 'Run 30 days × 10 seeds'}</Button>} />
      {run.isError && <Alert severity="error">{errorText(run.error)}</Alert>}
      {list.isLoading && <Loading />}
      <ErrorNote error={list.error} />
      {latest && (
        <Paper sx={{ p: 3, mb: 3 }}>
          <Typography variant="body2" color="text.secondary">Run {whenIst(latest.createdAt)} · seeds {latest.params.firstSeed}-{latest.params.firstSeed + latest.params.seeds - 1} · {latest.params.days} days</Typography>
          <Box sx={{ mt: 2 }}>
            {latest.result.policies.map((p) => (
              <Box key={p.policy} sx={{ mb: 2 }}>
                <Stack direction="row" sx={{ justifyContent: 'space-between' }}>
                  <Typography sx={{ fontWeight: 700 }}>{LABEL[p.policy]}</Typography>
                  <Typography sx={{ fontVariantNumeric: 'tabular-nums' }}>
                    attended {Math.round(p.attendanceRate * 1000) / 10}% · {p.attended} / {p.cancellations}
                    {' '}(seed range {Math.round(p.minAttendanceRate * 100)}-{Math.round(p.maxAttendanceRate * 100)}%)
                  </Typography>
                </Stack>
                <Box role="img" aria-label={`${LABEL[p.policy]} attended ${Math.round(p.attendanceRate * 100)} percent`}
                  sx={{ height: 14, bgcolor: tokens.wash, borderRadius: 7, overflow: 'hidden', mt: 0.5 }}>
                  <Box sx={{ width: `${p.attendanceRate * 100}%`, height: '100%', bgcolor: p.policy === 'PUBLIC_ONLY' ? tokens.done : tokens.brand }} />
                </Box>
              </Box>
            ))}
          </Box>
          <Table size="small">
            <TableHead><TableRow><TableCell>Policy</TableCell><TableCell>Cancelled</TableCell><TableCell>Recovered</TableCell>
              <TableCell>Attended</TableCell><TableCell>Offers</TableCell><TableCell>Expired</TableCell><TableCell>Declined</TableCell></TableRow></TableHead>
            <TableBody>
              {latest.result.policies.map((p) => (
                <TableRow key={p.policy}><TableCell>{LABEL[p.policy]}</TableCell><TableCell>{p.cancellations}</TableCell>
                  <TableCell>{p.recovered}</TableCell><TableCell>{p.attended}</TableCell><TableCell>{p.offers}</TableCell>
                  <TableCell>{p.offersExpired}</TableCell><TableCell>{p.offersDeclined}</TableCell></TableRow>
              ))}
            </TableBody>
          </Table>
          <Typography variant="body2" color="text.secondary" sx={{ mt: 1 }}>{latest.result.note}</Typography>
        </Paper>
      )}
    </>
  );
}
