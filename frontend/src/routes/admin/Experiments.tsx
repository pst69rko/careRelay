import { useQuery } from '@tanstack/react-query';
import { Alert, Box, Button, Table, TableBody, TableCell, TableHead, TableRow, Typography } from '@mui/material';
import { SETTINGS_TABS } from './ClinicSetup';
import { api } from '../../api/client';
import type { Experiment } from '../../api/types';
import { useAction } from '../../api/useAction';
import { say } from '../../components/toast';
import { Empty, ErrorNote, Loading, PageHeader, SectionTabs, TableBox, display, errorText } from '../../components/ui';
import { whenIst } from '../../time/ist';
import { tokens } from '../../theme';

const LABEL: Record<string, string> = {
  PUBLIC_ONLY: 'Open to everyone at once',
  OFFER_5M: 'Waiting list, 5 minutes to reply',
  OFFER_15M: 'Waiting list, 15 minutes to reply',
};

/** /admin/experiments (F46, P1): the same made-up cancellations replayed under three policies and several seeds. */
export function Experiments() {
  const list = useQuery({ queryKey: ['experiments'], queryFn: () => api<Experiment[]>('/admin/experiments') });
  const run = useAction<Experiment>({ invalidate: [['experiments']], onSuccess: () => say('New run finished.') });
  const latest = run.data ?? list.data?.[0];
  return (
    <>
      <PageHeader tight title="Settings" actions={<Button variant="contained" disabled={run.isPending} onClick={() => run.mutate({ path: '/admin/experiments' })}>
        {run.isPending ? 'Running' : latest ? 'Run again' : 'Run the simulation'}</Button>} />
      <SectionTabs items={SETTINGS_TABS} />
      <Typography variant="h2" sx={{ fontSize: 32, maxWidth: '24ch' }}>Which way of refilling cancelled times works best?</Typography>
      <Typography color="textSecondary" sx={{ mt: 1.5, maxWidth: '62ch', fontSize: 17 }}>
        Made-up data only. The same cancellations are replayed three ways{latest && `, over ${latest.params.days} days and ${latest.params.seeds} runs`}. Bars show the lowest and highest run.
      </Typography>
      {run.isError && <Alert severity="error" sx={{ mt: 3 }}>{errorText(run.error)}</Alert>}
      {list.isLoading && <Loading />}
      <ErrorNote error={list.error} />
      {list.data && !latest && <Empty title="No runs yet">Run the simulation to compare the three.</Empty>}
      {latest && (
        <>
          <Box sx={{ mt: 4 }}>
            {latest.result.policies.map((p) => {
              const [low, mid, high] = [p.minAttendanceRate, p.attendanceRate, p.maxAttendanceRate].map((x) => Math.round(x * 100));
              const colour = p.policy === 'PUBLIC_ONLY' ? '#6B8176' : tokens.pine;
              return (
                <Box key={p.policy} sx={{ py: 4, borderBottom: `1px solid ${tokens.line}`, display: 'flex', flexWrap: 'wrap', gap: '16px 40px', alignItems: 'center' }}>
                  <Box sx={{ flex: '1 1 260px' }}>
                    <Typography variant="h3" sx={{ fontSize: 24 }}>{LABEL[p.policy]}</Typography>
                    <Typography color="textSecondary" sx={{ mt: 0.5 }}>{p.attended} of {p.cancellations} cancelled times attended</Typography>
                  </Box>
                  <Box role="img" aria-label={`${mid} percent attended, from ${low} to ${high} across runs`}
                    sx={{ flex: '2 1 240px', height: 20, position: 'relative', background: `linear-gradient(${tokens.celadon}, ${tokens.celadon}) center / 100% 2px no-repeat` }}>
                    <Box component="span" sx={{ position: 'absolute', left: `${low}%`, width: `${high - low}%`, top: 7, height: 6, borderRadius: 3, bgcolor: colour, opacity: 0.4 }} />
                    <Box component="span" sx={{ position: 'absolute', left: `calc(${mid}% - 9px)`, top: 1, width: 18, height: 18, borderRadius: '50%', bgcolor: colour }} />
                  </Box>
                  <Box component="span" sx={{ ...display, fontSize: 48, width: 120, textAlign: { sm: 'right' } }}>{mid}%</Box>
                </Box>
              );
            })}
          </Box>
          <Box sx={{ mt: 7 }}>
            <TableBox minWidth={760}>
              <Table>
                <TableHead><TableRow>{['Way of refilling', 'Cancelled', 'Refilled', 'Attended', 'Offers', 'Ended', 'Declined'].map((h) => <TableCell key={h}>{h}</TableCell>)}</TableRow></TableHead>
                <TableBody>
                  {latest.result.policies.map((p) => (
                    <TableRow key={p.policy}>
                      <TableCell component="th" scope="row" sx={{ fontWeight: 500 }}>{LABEL[p.policy]}</TableCell>
                      {[p.cancellations, p.recovered, p.attended, p.offers, p.offersExpired, p.offersDeclined].map((n, i) => <TableCell key={i}>{n.toLocaleString('en-IN')}</TableCell>)}
                    </TableRow>
                  ))}
                </TableBody>
              </Table>
            </TableBox>
          </Box>
          <Typography variant="body2" color="textSecondary" sx={{ mt: 3, maxWidth: '80ch' }}>
            Run on {whenIst(latest.createdAt)}, seeds {latest.params.firstSeed} to {latest.params.firstSeed + latest.params.seeds - 1}. {latest.result.note}
          </Typography>
        </>
      )}
    </>
  );
}
