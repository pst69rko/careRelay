import { useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { Alert, Box, Button, Chip, CircularProgress, MenuItem, Paper, Stack, TextField, Typography } from '@mui/material';
import { api, ApiError } from '../api/client';
import type { DaySlots, Doctor, Schedule } from '../api/types';
import { useMe } from '../auth/useMe';
import { dayLabel, nextIstDates, rangeIst, shortDay, WEEKDAYS } from '../time/ist';
import { tokens } from '../theme';

const STATUS: Record<string, { label: string; fg: string; bg: string }> = {
  AVAILABLE: { label: 'Free', fg: tokens.avail, bg: tokens.avail2 },
  HELD: { label: 'Held', fg: tokens.held, bg: tokens.held2 },
  OFFERED: { label: 'Offered', fg: tokens.brand, bg: tokens.brand2 },
  BOOKED: { label: 'Booked', fg: tokens.brand, bg: tokens.brand2 },
  RECOVERY: { label: 'Recovery', fg: tokens.brand, bg: '#fff' },
  REVIEW: { label: 'Review', fg: tokens.review, bg: tokens.review2 },
  BLOCKED: { label: 'Blocked', fg: tokens.block, bg: tokens.block2 },
};

/**
 * Doctor "My schedule" and admin "Schedules": weekly hours and the generated times per day (Week 1 exit
 * criterion: generated schedule visible in the browser). The hours editor with preview and publish comes later;
 * the API for it already exists.
 */
export function DoctorSchedule() {
  const { data: me } = useMe();
  const isAdmin = me?.role === 'ADMIN';
  const doctors = useQuery({ queryKey: ['doctors', ''], queryFn: () => api<Doctor[]>('/doctors'), enabled: isAdmin });
  const [chosen, setChosen] = useState('');
  const doctorId = isAdmin ? chosen || doctors.data?.[0]?.id || '' : me?.profile.doctorId ?? '';
  const days = nextIstDates(7);
  const [day, setDay] = useState(days[0]);

  const schedule = useQuery({
    queryKey: ['schedule', doctorId],
    queryFn: () => api<Schedule>(`/doctors/${doctorId}/schedule`),
    enabled: !!doctorId,
  });
  const slots = useQuery({
    queryKey: ['daySlots', doctorId, day],
    queryFn: () => api<DaySlots>(`/doctors/${doctorId}/slots?date=${day}`),
    enabled: !!doctorId,
  });

  const byDay = new Map<number, Schedule['rules']>();
  schedule.data?.rules.forEach((r) => byDay.set(r.weekday, [...(byDay.get(r.weekday) ?? []), r]));

  return (
    <>
      <Typography variant="h1">{isAdmin ? 'Schedules' : 'My schedule'}</Typography>
      <Typography color="text.secondary" sx={{ mt: 1, maxWidth: '62ch' }}>
        Weekly hours turn into bookable times for the next 28 days. All times are clinic time (IST).
      </Typography>

      {isAdmin && (
        <TextField select label="Doctor" value={doctorId} onChange={(e) => setChosen(e.target.value)} sx={{ mt: 3, minWidth: 260 }}>
          {doctors.data?.map((d) => <MenuItem key={d.id} value={d.id}>{d.displayName} · {d.specialty}</MenuItem>) ?? []}
        </TextField>
      )}

      {(schedule.isError || slots.isError) && (
        <Alert severity="error" sx={{ mt: 3 }}>
          {[schedule.error, slots.error].find((e) => e instanceof ApiError)?.message ?? 'Could not load the schedule.'}
        </Alert>
      )}

      <Box sx={{ mt: 3, display: 'flex', flexWrap: 'wrap', gap: 3, alignItems: 'flex-start' }}>
        <Paper component="section" sx={{ p: 2.5, flex: '1 1 320px' }} aria-labelledby="hours-h">
          <Typography variant="h2" id="hours-h">Weekly hours</Typography>
          {schedule.isLoading && <CircularProgress sx={{ mt: 2 }} aria-label="Loading hours" />}
          {schedule.data && schedule.data.rules.length === 0 && (
            <Typography color="text.secondary" sx={{ mt: 1.5 }}>No hours published yet.</Typography>
          )}
          <Box component="dl" sx={{ mt: 1.5, mb: 0 }}>
            {[1, 2, 3, 4, 5, 6, 7].filter((d) => byDay.has(d)).map((d) => (
              <Box key={d} sx={{ display: 'flex', gap: 2, py: 1, borderTop: `1px solid ${tokens.line}` }}>
                <Box component="dt" sx={{ fontWeight: 700, width: 110 }}>{WEEKDAYS[d]}</Box>
                <Box component="dd" sx={{ m: 0 }}>
                  {byDay.get(d)!.map((r, i) => (
                    <div key={i}>
                      {r.localStart.slice(0, 5)}-{r.localEnd.slice(0, 5)}, {r.durationMinutes} min
                      {r.breaks.length > 0 && (
                        <Typography component="span" variant="body2" color="text.secondary">
                          {' '}(break {r.breaks.map((b) => `${b.localStart.slice(0, 5)}-${b.localEnd.slice(0, 5)}`).join(', ')})
                        </Typography>
                      )}
                    </div>
                  ))}
                </Box>
              </Box>
            ))}
          </Box>
          {schedule.data && (
            <Typography variant="body2" color="text.secondary" sx={{ mt: 1.5 }}>
              Version {schedule.data.scheduleVersion}. Editing hours arrives in a later release.
            </Typography>
          )}
        </Paper>

        <Paper component="section" sx={{ p: 2.5, flex: '999 1 520px' }} aria-labelledby="times-h">
          <Typography variant="h2" id="times-h">Generated times</Typography>
          <Stack direction="row" sx={{ mt: 1.5, gap: 0.75, flexWrap: 'wrap' }}>
            {days.map((d) => (
              <Button key={d} size="small" variant={d === day ? 'contained' : 'outlined'} aria-pressed={d === day} onClick={() => setDay(d)}>
                {shortDay(d)}
              </Button>
            ))}
          </Stack>
          <Typography variant="h3" sx={{ mt: 2.5 }}>{dayLabel(day)}</Typography>
          {slots.isLoading && <CircularProgress sx={{ mt: 2 }} aria-label="Loading times" />}
          {slots.data && slots.data.items.length === 0 && (
            <Typography color="text.secondary" sx={{ mt: 1 }}>No times on this day.</Typography>
          )}
          <Box component="ul" sx={{ listStyle: 'none', p: 0, mt: 1.5, display: 'grid', gap: 1, gridTemplateColumns: 'repeat(auto-fill, minmax(220px, 1fr))' }}>
            {slots.data?.items.map((s) => {
              const st = STATUS[s.status] ?? { label: s.status, fg: tokens.done, bg: tokens.done2 };
              return (
                <Box component="li" key={s.id} sx={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center',
                  border: `1px solid ${tokens.line}`, borderRadius: 2, px: 1.5, py: 1 }}>
                  <span style={{ fontVariantNumeric: 'tabular-nums' }}>{rangeIst(s.startAt, s.endAt)}</span>
                  <Chip size="small" label={st.label} sx={{ color: st.fg, bgcolor: st.bg, fontWeight: 700 }} />
                </Box>
              );
            })}
          </Box>
        </Paper>
      </Box>
    </>
  );
}
