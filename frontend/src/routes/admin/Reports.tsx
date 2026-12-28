import { useState, type ReactNode } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Box, Table, TableBody, TableCell, TableHead, TableRow, Typography } from '@mui/material';
import { api } from '../../api/client';
import type { Doctor, Ratio, Report } from '../../api/types';
import { DateField } from '../../components/Calendar';
import { ErrorNote, Hero, Loading, PageHeader, Pick, SectionTabs, TableBox, TickGauge, display } from '../../components/ui';
import { addDays, todayIst, whenIst } from '../../time/ist';
import { tokens } from '../../theme';

export const REPORT_TABS = [{ to: '/admin/reports', label: 'Clinic report' }, { to: '/admin/experiments', label: 'Policy simulation' }];

const plural = (n: number, one: string) => `${n} ${n === 1 ? one : one + 's'}`;

/** A percentage with the counts behind it (spec 18: always show both). */
function RatioRow({ label, r, of, note }: { label: string; r: Ratio; of: string; note: string }) {
  return (
    <Box sx={{ py: 3.5, borderBottom: `1px solid ${tokens.line}` }}>
      <Box sx={{ display: 'flex', flexWrap: 'wrap', gap: '4px 24px', alignItems: 'baseline' }}>
        <Typography variant="h3" sx={{ fontSize: 23, flex: '1 1 220px' }}>{label}</Typography>
        <Box component="span" sx={{ ...display, fontSize: r.percent == null ? 24 : 44, color: r.percent == null ? tokens.ink2 : tokens.ink }}>{r.percent == null ? 'No data yet' : `${r.percent}%`}</Box>
      </Box>
      <Box aria-hidden="true" sx={{ height: 6, borderRadius: 3, bgcolor: tokens.celadon, mt: 1.75, mb: 1.5 }}><Box sx={{ width: `${r.percent ?? 0}%`, height: 6, borderRadius: 3, bgcolor: tokens.pine }} /></Box>
      <Typography color="textSecondary">{r.numerator} of {r.denominator} {of}. {note}</Typography>
    </Box>
  );
}

function Figure({ label, value }: { label: string; value: ReactNode }) {
  return (
    <Box sx={{ py: 2.25, borderBottom: `1px solid ${tokens.line}`, display: 'flex', gap: 2, alignItems: 'baseline' }}>
      <Box component="dt" sx={{ flex: 1 }}>{label}</Box><Box component="dd" sx={{ m: 0, fontSize: 20, fontVariantNumeric: 'tabular-nums' }}>{value}</Box>
    </Box>
  );
}

/** /admin/reports (F39): what was refilled first, then use of time, attribution, access gained and workload. */
export function Reports() {
  const today = todayIst();
  const [range, setRange] = useState({ from: addDays(today, -27), to: today });
  const [doctorId, setDoctorId] = useState('');
  const doctors = useQuery({ queryKey: ['doctors', ''], queryFn: () => api<Doctor[]>('/doctors') });
  const report = useQuery({ queryKey: ['report', range.from, range.to, doctorId],
    queryFn: () => api<Report>(`/reports/clinic?from=${range.from}&to=${range.to}${doctorId ? `&doctorId=${doctorId}` : ''}`) });
  const r = report.data;
  const cancelled = r?.bookingRecovery.denominator ?? 0;
  const ticks = Math.min(60, cancelled);

  return (
    <>
      <PageHeader tight title="Reports" actions={<>
        <Box sx={{ width: 190 }}><Pick label="Doctor" value={doctorId} onChange={setDoctorId} options={[['', 'Every doctor'], ...(doctors.data ?? []).map((d): [string, string] => [d.id, d.displayName])]} /></Box>
        <Box sx={{ width: 350, maxWidth: '100%' }}><DateField range label="Period" value={range.from} to={range.to} onPick={(from, to) => setRange({ from, to })} quick={{ label: 'Last 28 days', from: addDays(today, -27), to: today }} /></Box>
      </>} />
      <SectionTabs items={REPORT_TABS} />
      {report.isLoading && <Loading />}
      <ErrorNote error={report.error} onRetry={() => report.refetch()} />
      {r && (
        <>
          <Hero sx={{ mb: 7, display: 'flex', flexWrap: 'wrap', gap: 4, alignItems: 'center' }}>
            {cancelled === 0 ? <Typography variant="h2" sx={{ fontSize: { xs: 30, sm: 40 } }}>No patient cancelled a visit in this period</Typography> : <>
              <Box sx={{ flex: '1 1 400px' }}>
                <Typography sx={{ fontSize: 20, maxWidth: '26ch' }}>Of {plural(cancelled, 'visit')} patients cancelled, the clinic refilled</Typography>
                <Typography component="p" sx={{ ...display, fontSize: 'clamp(88px, 14vw, 152px)', mt: 1, mb: 1.5 }}>{r.bookingRecovery.numerator || 'None'}</Typography>
                <Typography sx={{ color: tokens.onPine, fontSize: 18 }}>
                  {r.bookingRecovery.numerator > 0 && `${r.attendedRecovery.numerator} of those ${r.attendedRecovery.numerator === 1 ? 'was' : 'were'} attended.`}
                  {r.minutesToRefill != null && ` On average a freed time was taken in ${plural(r.minutesToRefill, 'minute')}.`}
                </Typography>
              </Box>
              {/* A handful of marks does not read as a dial. */}
              {ticks >= 12 && <TickGauge count={ticks} lit={Math.round((ticks * r.bookingRecovery.numerator) / cancelled)} label={`${r.bookingRecovery.numerator} of ${cancelled} refilled`} sx={{ width: { xs: 220, sm: 300 }, mx: 3 }} />}
            </>}
          </Hero>
          <Box sx={{ display: 'grid', gridTemplateColumns: { xs: 'minmax(0, 1fr)', md: '1fr 1fr' }, gap: '56px 72px' }}>
            <Box component="section">
              <Typography variant="h2" sx={{ fontSize: 32 }}>How well time was used</Typography>
              <RatioRow label="Times used" r={r.utilisation} of="past times" note="Blocked times are left out." />
              <RatioRow label="Cancelled times rebooked" r={r.bookingRecovery} of="cancelled times" note="A time counts once." />
              <RatioRow label="Rebooked and attended" r={r.attendedRecovery} of="cancelled times"
                note={`${r.replacementOutcomes.missed} missed, ${r.replacementOutcomes.unknown} not recorded, ${r.replacementOutcomes.upcoming} still to come.`} />
            </Box>
            <Box component="section">
              <Typography variant="h2" sx={{ fontSize: 32, mb: 1.25 }}>How times were refilled</Typography>
              <Box component="dl" sx={{ m: 0 }}>
                <Figure label="From the waiting list" value={r.filledByChannel.WAITLIST ?? 0} />
                <Figure label="Booked by patients" value={r.filledByChannel.PUBLIC ?? 0} />
                <Figure label="Booked by reception" value={r.filledByChannel.STAFF ?? 0} />
                <Figure label="Visits brought forward" value={r.earlierMoves} />
                <Figure label="Typical time gained" value={r.medianDaysGained == null ? 'None yet' : plural(r.medianDaysGained, 'day')} />
                <Figure label="Blocked by the clinic" value={r.providerRemovedSlots} />
                <Figure label="Calls nobody made in time" value={r.uncoveredCallTasks} />
                <Figure label="Messages for each refilled time" value={r.notificationsPerRecovered ?? 'None yet'} />
              </Box>
            </Box>
          </Box>
          <Box component="section" sx={{ mt: 9 }}>
            <Typography variant="h2" sx={{ fontSize: 32, mb: 3 }}>Offers</Typography>
            {r.offersByChannel.length === 0 ? <Typography color="textSecondary">No offers in this period.</Typography> : (
              <TableBox minWidth={620}>
                <Table>
                  <TableHead><TableRow>{['Sent by', 'Offers', 'Accepted', 'Declined', 'Ended', 'Withdrawn'].map((h) => <TableCell key={h}>{h}</TableCell>)}</TableRow></TableHead>
                  <TableBody>
                    {r.offersByChannel.map((c) => (
                      <TableRow key={c.channel}>
                        <TableCell component="th" scope="row" sx={{ fontWeight: 500 }}>{c.channel === 'CALL' ? 'Phone' : 'Inbox'}</TableCell>
                        {[c.offers, c.accepted, c.declined, c.expired, c.revoked].map((n, i) => <TableCell key={i}>{n}</TableCell>)}
                      </TableRow>
                    ))}
                  </TableBody>
                </Table>
              </TableBox>
            )}
          </Box>
          <Typography color="textSecondary" sx={{ mt: 3.5 }}>
            Still to do: {plural(r.openCases, 'visit')} to rebook, {plural(r.openTasks, 'call')} and {plural(r.reviewOverdue, 'overdue review')}. Phone offers took {plural(r.callAttempts, 'call attempt')}.
            Worked out on {whenIst(r.evaluatedAt)}.
          </Typography>
        </>
      )}
    </>
  );
}
