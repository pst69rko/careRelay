import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Box, Paper, Stack, Table, TableBody, TableCell, TableHead, TableRow, TextField, Typography } from '@mui/material';
import { api } from '../../api/client';
import type { Ratio, Report } from '../../api/types';
import { ErrorNote, Loading, PageHeader, Stat, humanize } from '../../components/ui';
import { nextIstDates, todayIst, whenIst } from '../../time/ist';
import { tokens } from '../../theme';

function pct(r: Ratio) {
  return r.percent == null ? 'unavailable' : `${r.percent}%`;
}

/** Horizontal bar, labelled with numerator and denominator (spec 18: always show both). */
function RatioBar({ label, r }: { label: string; r: Ratio }) {
  const w = r.percent ?? 0;
  return (
    <Box sx={{ mb: 2 }}>
      <Stack direction="row" sx={{ justifyContent: 'space-between' }}>
        <Typography sx={{ fontWeight: 700 }}>{label}</Typography>
        <Typography sx={{ fontVariantNumeric: 'tabular-nums' }}>{pct(r)} · {r.numerator} / {r.denominator}</Typography>
      </Stack>
      <Box sx={{ height: 12, bgcolor: tokens.wash, borderRadius: 6, overflow: 'hidden', mt: 0.5 }}
        role="img" aria-label={`${label} ${pct(r)}`}>
        <Box sx={{ width: `${w}%`, height: '100%', bgcolor: tokens.brand }} />
      </Box>
    </Box>
  );
}

/** /admin/reports (F39): utilisation, booking and attended recovery, attribution, access gained and workload. */
export function Reports() {
  const today = todayIst();
  const [from, setFrom] = useState(nextIstDates(1, new Date(Date.now() - 27 * 86400_000))[0]);
  const [to, setTo] = useState(today);
  const report = useQuery({ queryKey: ['report', from, to], queryFn: () => api<Report>(`/reports/clinic?from=${from}&to=${to}`) });
  const r = report.data;
  return (
    <>
      <PageHeader title="Clinic report" intro="Every percentage shows its numerator and denominator. Missing outcomes count as unknown, never as attended."
        actions={<>
          <TextField type="date" size="small" label="From" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField type="date" size="small" label="To" value={to} onChange={(e) => setTo(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        </>} />
      {report.isLoading && <Loading />}
      <ErrorNote error={report.error} onRetry={() => report.refetch()} />
      {r && (
        <>
          <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>Evaluated {whenIst(r.evaluatedAt)}</Typography>
          <Paper sx={{ p: 3, mb: 3 }}>
            <RatioBar label="Utilisation (completed / serviceable past times)" r={r.utilisation} />
            <RatioBar label="Booking recovery (cancelled times rebooked)" r={r.bookingRecovery} />
            <RatioBar label="Attended recovery (rebooked and completed)" r={r.attendedRecovery} />
            <Typography variant="body2" color="text.secondary">
              Replacements: {r.replacementOutcomes.completed} completed, {r.replacementOutcomes.missed} missed,{' '}
              {r.replacementOutcomes.unknown} unknown, {r.replacementOutcomes.upcoming} upcoming. Provider-removed times: {r.providerRemovedSlots}.
            </Typography>
          </Paper>
          <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap', mb: 3 }}>
            {Object.entries(r.filledByChannel).map(([k, v]) => <Stat key={k} label={`Filled via ${humanize(k)}`} value={v} />)}
            <Stat label="Earlier moves" value={r.earlierMoves} hint={`median ${r.medianDaysGained ?? 'n/a'} days gained`} />
            <Stat label="Minutes to refill" value={r.minutesToRefill ?? 'n/a'} />
            <Stat label="Open cases / tasks" value={`${r.openCases} / ${r.openTasks}`} hint={`${r.reviewOverdue} reviews overdue`} />
          </Stack>
          <Paper>
            <Table>
              <TableHead><TableRow><TableCell>Offer channel</TableCell><TableCell>Offers</TableCell><TableCell>Accepted</TableCell>
                <TableCell>Declined</TableCell><TableCell>Expired</TableCell><TableCell>Revoked / failed</TableCell></TableRow></TableHead>
              <TableBody>
                {r.offersByChannel.map((c) => (
                  <TableRow key={c.channel}><TableCell>{humanize(c.channel)}</TableCell><TableCell>{c.offers}</TableCell>
                    <TableCell>{c.accepted}</TableCell><TableCell>{c.declined}</TableCell><TableCell>{c.expired}</TableCell>
                    <TableCell>{c.revoked}</TableCell></TableRow>
                ))}
                {r.offersByChannel.length === 0 && <TableRow><TableCell colSpan={6}>No offers in this period.</TableCell></TableRow>}
              </TableBody>
            </Table>
          </Paper>
          <Typography variant="body2" color="text.secondary" sx={{ mt: 2 }}>
            Call attempts {r.callAttempts} · phone offers nobody tried {r.uncoveredCallTasks} · notifications per recovered visit {r.notificationsPerRecovered ?? 'n/a'}
          </Typography>
        </>
      )}
    </>
  );
}
