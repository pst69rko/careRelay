import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Box, Button, Typography } from '@mui/material';
import { api } from '../api/client';
import type { Schedule } from '../api/types';
import { ErrorNote } from '../components/ui';
import { shortDay, todayIst } from '../time/ist';
import { HoursEditor } from './HoursEditor';
import { describeWeek, weekOn } from './hours';

/** A doctor's weekly hours in words, and the editor behind a link. */
export function WeeklyHours({ doctorId, name }: { doctorId: string; name?: string }) {
  const schedule = useQuery({ queryKey: ['schedule', doctorId], queryFn: () => api<Schedule>(`/doctors/${doctorId}/schedule`), enabled: !!doctorId });
  const [editing, setEditing] = useState(false);
  const hours = schedule.data && describeWeek(weekOn(schedule.data.rules, todayIst()));
  // Hours published for a later day are named here, so publishing has a visible result before they start.
  const nextStart = schedule.data?.rules.map((r) => r.effectiveFrom).filter((d) => d > todayIst()).sort()[0];
  const nextHours = nextStart && describeWeek(weekOn(schedule.data!.rules, nextStart));
  const text = <>
    <ErrorNote error={schedule.error} />
    {hours?.length === 0 && !nextHours && <Typography color="textSecondary">No hours yet, so nobody can book.</Typography>}
    {hours?.map(([days, words]) => <Typography key={days} color="textSecondary">{days}, {words}.</Typography>)}
    {nextHours && (
      <Box sx={{ mt: hours?.length ? 1 : 0 }}>
        <Typography sx={{ fontWeight: 500 }}>From {shortDay(nextStart)}</Typography>
        {nextHours.length === 0 && <Typography color="textSecondary">Closed.</Typography>}
        {nextHours.map(([days, words]) => <Typography key={days} color="textSecondary">{days}, {words}.</Typography>)}
      </Box>
    )}
  </>;
  const edit = schedule.data && <Button variant="text" aria-label={name && `Edit hours of ${name}`} onClick={() => setEditing(true)}>Edit hours</Button>;
  return (
    <>
      {name ? <>
        <Typography sx={{ flex: '0 1 200px', fontSize: 18 }}>{name}</Typography><Box sx={{ flex: '1 1 320px' }}>{text}</Box>{edit}
      </> : <>
        <Typography variant="h3" component="h2" sx={{ mb: 0.75 }}>Weekly hours</Typography>{text}{edit}
      </>}
      {editing && schedule.data && <HoursEditor schedule={schedule.data} onClose={() => setEditing(false)} />}
    </>
  );
}
