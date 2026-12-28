import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Box, Button, Typography } from '@mui/material';
import { api } from '../../api/client';
import type { Roster } from '../../api/types';
import { useAction } from '../../api/useAction';
import { DateField } from '../../components/Calendar';
import { say } from '../../components/toast';
import { Empty, ErrorNote, Hero, Loading, PageHeader, Row, Rows, Status, display, onPine } from '../../components/ui';
import { dayLabel, timeIst, todayIst } from '../../time/ist';
import { tokens } from '../../theme';
import { visitWord } from '../../words';
import { PatientHistory } from './PatientHistory';

type Item = Roster['items'][number];
const NEXT_STEP: Record<string, { label: string; to: string; done: string }> = {
  CHECKED_IN: { label: 'Start visit', to: 'IN_PROGRESS', done: 'Visit started.' },
  IN_PROGRESS: { label: 'Complete visit', to: 'COMPLETED', done: 'Visit completed.' },
};

/** /doctor/today (F31-F33): who to see now, then the rest of the day. The front desk checks patients in. */
export function DoctorToday() {
  const [date, setDate] = useState(todayIst());
  const [open, setOpen] = useState<Item | null>(null);
  const roster = useQuery({ queryKey: ['roster', date], queryFn: () => api<Roster>(`/roster?date=${date}`) });
  const move = useAction({ invalidate: [['roster']] });
  const items = roster.data?.items ?? [];
  const isToday = date === todayIst();
  const now = isToday ? items.find((r) => r.status === 'IN_PROGRESS') ?? items.find((r) => r.status === 'CHECKED_IN') ?? items.find((r) => r.flags.includes('NEXT')) : undefined;
  const missing = items.filter((r) => r.flags.includes('OUTCOME_UNKNOWN')).length;
  const step = (r: Item) => {
    const s = NEXT_STEP[r.status];
    move.mutate({ path: `/appointments/${r.appointmentId}/transition`, json: { targetState: s.to, version: r.version } }, { onSuccess: () => say(s.done) });
  };

  return (
    <>
      <PageHeader title={dayLabel(date)}
        intro={roster.data && [`${items.length} ${items.length === 1 ? 'visit' : 'visits'}${isToday ? ' today' : ''}.`,
          missing > 0 && `${missing} ${missing === 1 ? 'needs' : 'need'} an outcome from the front desk.`].filter(Boolean).join(' ')}
        actions={<Box sx={{ width: 240 }}><DateField label="Day" value={date} onPick={setDate} /></Box>} />
      {roster.isLoading && <Loading />}
      <ErrorNote error={roster.error ?? move.error} onRetry={() => { move.reset(); roster.refetch(); }} />
      {isToday && items.length > 0 && (
        <Hero sx={{ display: 'flex', flexWrap: 'wrap', gap: 4, alignItems: 'flex-end' }}>
          {now ? (
            <>
              <Box sx={{ flex: '1 1 360px' }}>
                <Typography sx={{ color: tokens.onPine, fontSize: 18 }}>
                  {now.status === 'IN_PROGRESS' ? 'With you now' : now.status === 'CHECKED_IN' ? 'Checked in, ready for you' : 'Next, not arrived yet'}
                </Typography>
                <Typography component="p" sx={{ ...display, fontSize: 'clamp(56px, 8vw, 96px)', mt: 1 }}>{now.patientAlias}</Typography>
                <Typography sx={{ mt: 1.5, fontSize: 18 }}>{timeIst(now.startAt)} to {timeIst(now.endAt)}{now.purpose && `, ${now.purpose}`}</Typography>
              </Box>
              {NEXT_STEP[now.status] && <Button variant="contained" sx={onPine} disabled={move.isPending} onClick={() => step(now)}>{NEXT_STEP[now.status].label}</Button>}
            </>
          ) : <Typography variant="h2" sx={{ fontSize: { xs: 34, sm: 44 } }}>No more visits today</Typography>}
        </Hero>
      )}
      {roster.data && items.length === 0 && <Empty title="No visits booked for this day" />}
      {items.length > 0 && (
        <Box sx={{ mt: isToday ? 5 : 0 }}>
          <Rows open label="Visits">
            {items.map((r) => {
              const [label, tone] = visitWord(r.status);
              return (
                <Row key={r.appointmentId} sx={{ opacity: tone === 'quiet' ? 0.7 : 1 }}>
                  <Box component="span" sx={{ ...display, fontSize: 28, width: 92 }}>{timeIst(r.startAt)}</Box>
                  <Box sx={{ flex: '1 1 200px' }}>
                    <Button variant="text" sx={{ fontSize: 18, minHeight: 28 }} aria-label={`${r.patientAlias}, earlier visits`} onClick={() => setOpen(r)}>{r.patientAlias}</Button>
                    {r.purpose && <Typography color="textSecondary">{r.purpose}</Typography>}
                  </Box>
                  <Status word={r.flags.includes('OUTCOME_UNKNOWN') ? ['Outcome not recorded', 'warn'] : r.flags.includes('OVERDUE') ? [`${label}, running over`, 'warn'] : [label, tone]} />
                  {r !== now && NEXT_STEP[r.status] && <Button variant="outlined" size="small" disabled={move.isPending} onClick={() => step(r)}>{NEXT_STEP[r.status].label}</Button>}
                </Row>
              );
            })}
          </Rows>
        </Box>
      )}
      {open && <PatientHistory patientId={open.patientId} name={open.patientAlias} onClose={() => setOpen(null)} />}
    </>
  );
}
