import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Box, Button, Typography } from '@mui/material';
import { api } from '../../api/client';
import type { Roster } from '../../api/types';
import { useAction } from '../../api/useAction';
import { DateField } from '../../components/Calendar';
import { say } from '../../components/toast';
import { Empty, ErrorNote, Hero, Loading, PageHeader, Row, Rows, Status, display, onPine } from '../../components/ui';
import { dayLabel, serverNow, timeIst, todayIst } from '../../time/ist';
import { tokens } from '../../theme';
import { isActive, visitWord } from '../../words';
import { PatientHistory } from './PatientHistory';

type Item = Roster['items'][number];
/** /doctor/today (F31-F33): who to see now, then the rest of the day. Three statuses, one step: completed. */
export function DoctorToday() {
  const [date, setDate] = useState(todayIst());
  const [open, setOpen] = useState<Item | null>(null);
  const roster = useQuery({ queryKey: ['roster', date], queryFn: () => api<Roster>(`/roster?date=${date}`) });
  const move = useAction({ invalidate: [['roster']] });
  const items = roster.data?.items ?? [];
  const isToday = date === todayIst();
  const started = (r: Item) => new Date(r.startAt) <= serverNow();
  const now = isToday ? items.find((r) => isActive(r.status) && new Date(r.endAt) > serverNow()) : undefined;
  const complete = (r: Item) => move.mutate({ path: `/appointments/${r.appointmentId}/transition`, json: { targetState: 'COMPLETED', version: r.version } },
    { onSuccess: () => say('Completed.') });

  return (
    <>
      <PageHeader title={dayLabel(date)}
        intro={roster.data && `${items.length} ${items.length === 1 ? 'visit' : 'visits'}${isToday ? ' today' : ''}.`}
        actions={<Box sx={{ width: 240 }}><DateField label="Day" value={date} onPick={setDate} /></Box>} />
      {roster.isLoading && <Loading />}
      <ErrorNote error={roster.error ?? move.error} onRetry={() => { move.reset(); roster.refetch(); }} />
      {isToday && items.length > 0 && (
        <Hero sx={{ display: 'flex', flexWrap: 'wrap', gap: 4, alignItems: 'flex-end' }}>
          {now ? (
            <>
              <Box sx={{ flex: '1 1 360px' }}>
                <Typography sx={{ color: tokens.onPine, fontSize: 18 }}>
                  {started(now) ? 'Now' : 'Next'}
                </Typography>
                <Typography component="p" sx={{ ...display, fontSize: 'clamp(56px, 8vw, 96px)', mt: 1 }}>{now.patientAlias}</Typography>
                <Typography sx={{ mt: 1.5, fontSize: 18 }}>{timeIst(now.startAt)} to {timeIst(now.endAt)}{now.purpose && `, ${now.purpose}`}</Typography>
              </Box>
              {started(now) && <Button variant="contained" sx={onPine} disabled={move.isPending} onClick={() => complete(now)}>Mark as completed</Button>}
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
                  <Status word={[label, tone]} />
                  {r !== now && isActive(r.status) && started(r) && <Button variant="outlined" size="small" disabled={move.isPending} onClick={() => complete(r)}>Mark as completed</Button>}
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
