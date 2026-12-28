import { useEffect, useState } from 'react';
import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { Alert, Box, Button, FormControlLabel, Stack, Switch, Typography } from '@mui/material';
import { api, ApiError } from '../api/client';
import type { Schedule, SchedulePreview } from '../api/types';
import { useAction } from '../api/useAction';
import { DateField } from '../components/Calendar';
import { say } from '../components/toast';
import { Pick, SidePanel, TimePick, errorText } from '../components/ui';
import { WEEKDAYS, addDays, dayLabel, shortWhen, todayIst } from '../time/ist';
import { tokens } from '../theme';
import { describeDay, publishRequest, weekOn, weekProblems, type DayPlan, type Week } from './hours';

const plural = (n: number, one: string) => `${n} ${n === 1 ? one : one + 's'}`;

/**
 * Weekly hours (F07-F11): switch days on and off, set periods and breaks, choose the visit length and the first day.
 * The effect on published times is checked while editing; hours that would drop a booked time cannot be published.
 */
export function HoursEditor({ schedule, onClose }: { schedule: Schedule; onClose: () => void }) {
  const tomorrow = addDays(todayIst(), 1);
  const [start, setStart] = useState(tomorrow);
  const [week, setWeek] = useState<Week>(() => weekOn(schedule.rules, tomorrow));
  const [closed, setClosed] = useState<Record<number, DayPlan>>({});
  const [open, setOpen] = useState<number | null>(null);

  const periods = Object.values(week).flatMap((d) => d.periods);
  const lengths = [...new Set(periods.map((p) => p.length))];
  const length = lengths.length > 1 ? '' : String(lengths[0] ?? schedule.defaultDurationMinutes);
  const problems = weekProblems(week);
  const request = publishRequest(schedule, week, start);
  const body = JSON.stringify(request);
  const [checked, setChecked] = useState(body);
  useEffect(() => {
    const t = setTimeout(() => setChecked(body), 400);
    return () => clearTimeout(t);
  }, [body]);
  const preview = useQuery({
    queryKey: ['schedulePreview', schedule.doctorId, schedule.scheduleVersion, checked],
    queryFn: () => api<SchedulePreview>(`/doctors/${schedule.doctorId}/schedule/preview`, { method: 'POST', json: JSON.parse(checked) }),
    enabled: problems.length === 0 && checked === body,
    placeholderData: keepPreviousData,
  });
  const publish = useAction({
    invalidate: [['schedule'], ['daySlots'], ['board'], ['slots']],
    onSuccess: () => { say('Hours published.'); onClose(); },
  });

  const setDay = (d: number, plan: DayPlan) => setWeek({ ...week, [d]: plan });
  const usual = (): DayPlan => Object.values(week).find((p) => p.periods.length > 0) ?? { breaks: [], periods: [
    { from: '09:00', to: '12:00', length: schedule.defaultDurationMinutes, locationId: null },
    { from: '14:00', to: '17:00', length: schedule.defaultDurationMinutes, locationId: null }] };
  const flip = (d: number, on: boolean) => {
    if (!on) { setClosed({ ...closed, [d]: week[d] }); if (open === d) setOpen(null); }
    setDay(d, on ? closed[d] ?? usual() : { periods: [], breaks: [] });
  };
  const later = schedule.rules.filter((r) => r.effectiveFrom > start).map((r) => r.effectiveFrom).sort()[0];
  const p = preview.data;
  const conflicts = p?.conflicts ?? [];
  const settled = checked === body && !preview.isFetching;

  return (
    <SidePanel title="Weekly hours" onClose={onClose} width={620}>
      <Box sx={{ mt: 2.5 }}>
        {[1, 2, 3, 4, 5, 6, 7].map((d) => {
          const plan = week[d];
          const on = plan.periods.length > 0;
          return (
            <Box key={d} sx={{ borderBottom: `1px solid ${tokens.line}`, py: 1 }}>
              <Box sx={{ display: 'flex', flexWrap: 'wrap', columnGap: 2.5, alignItems: 'center', minHeight: 48 }}>
                <FormControlLabel sx={{ m: 0, width: 160 }} label={WEEKDAYS[d]} control={<Switch checked={on} onChange={(_, v) => flip(d, v)} />} />
                <Box component="span" sx={{ flex: '1 1 200px', color: on ? 'text.primary' : 'text.secondary' }}>{describeDay(plan)}</Box>
                {on && <Button variant="text" aria-expanded={open === d} aria-label={`Change ${WEEKDAYS[d]}`} onClick={() => setOpen(open === d ? null : d)}>{open === d ? 'Close' : 'Change'}</Button>}
              </Box>
              {on && open === d && <DayEditor day={WEEKDAYS[d]} plan={plan} onChange={(next) => setDay(d, next)}
                onCopy={() => { setWeek(Object.fromEntries(Object.entries(week).map(([k, x]) => [k, x.periods.length ? plan : x])) as Week); setOpen(null); }} />}
            </Box>
          );
        })}
      </Box>
      <Box sx={{ display: 'grid', gridTemplateColumns: { sm: '1fr 1fr' }, gap: '20px 32px', mt: 3 }}>
        <Pick label="Visit length" value={length}
          options={[...(lengths.length > 1 ? [['', 'Different by day'] as [string, string]] : []), ['15', '15 minutes'], ['30', '30 minutes'], ['60', '60 minutes']]}
          onChange={(v) => v && setWeek(Object.fromEntries(Object.entries(week).map(([k, x]) =>
            [k, { ...x, periods: x.periods.map((q) => ({ ...q, length: Number(v) })) }])) as Week)} />
        <DateField label="Starts on" value={start} min={todayIst()} onPick={setStart} />
      </Box>

      <Box aria-live="polite" sx={{ my: 3 }}>
        {problems.length > 0 && <Alert severity="warning">{problems.join(' ')}</Alert>}
        {problems.length === 0 && preview.isError && <Alert severity="error">{errorText(preview.error)}</Alert>}
        {problems.length === 0 && p && conflicts.length > 0 && (
          <Alert severity="warning">
            {plural(conflicts.length, 'time')} already taken by patients would be lost: {conflicts.slice(0, 4).map((c) => shortWhen(c.startAt)).join('; ')}
            {conflicts.length > 4 && ` and ${conflicts.length - 4} more`}. Use Time off for those days first, or start later.
          </Alert>
        )}
        {problems.length === 0 && p && conflicts.length === 0 && (
          <Typography color="textSecondary">
            {p.added.length + p.retired.length === 0 ? 'No published time changes yet.'
              : `From ${dayLabel(start)}: ${plural(p.added.length, 'free time')} added, ${p.retired.length} removed.`} Booked visits stay as they are.
          </Typography>
        )}
        {later && <Typography color="textSecondary" sx={{ mt: 1 }}>This replaces the hours already planned from {dayLabel(later)}.</Typography>}
        {publish.isError && (
          <Alert severity="error" sx={{ mt: 2 }}>
            {publish.error instanceof ApiError && publish.error.code === 'STALE_VERSION'
              ? 'Someone else changed these hours while you were editing. Close this panel and open it again to see them.' : errorText(publish.error)}
          </Alert>
        )}
      </Box>
      <Button variant="contained" disabled={problems.length > 0 || !p || conflicts.length > 0 || !settled || publish.isPending}
        onClick={() => publish.mutate({ path: `/doctors/${schedule.doctorId}/schedule`, method: 'PUT', json: request,
          headers: { 'If-Match': `"${schedule.scheduleVersion}"` } })}>
        Publish hours
      </Button>
    </SidePanel>
  );
}

function DayEditor({ day, plan, onChange, onCopy }: { day: string; plan: DayPlan; onChange: (p: DayPlan) => void; onCopy: () => void }) {
  const { periods, breaks } = plan;
  const last = periods.at(-1)!;
  const line = (name: string, x: { from: string; to: string }, set: (c: { from?: string; to?: string }) => void, remove?: () => void) => (
    <Box key={name} role="group" aria-label={`${day}, ${name.toLowerCase()}`} sx={{ display: 'grid', gridTemplateColumns: { xs: '1fr 1fr', sm: '110px 1fr 1fr 80px' }, gap: '4px 20px', alignItems: 'end' }}>
      <Typography sx={{ gridColumn: { xs: '1 / -1', sm: 'auto' }, pb: 1 }}>{name}</Typography>
      <TimePick label="From" step={15} value={x.from} onChange={(from) => set({ from })} />
      <TimePick label="To" step={15} value={x.to} onChange={(to) => set({ to })} />
      {remove ? <Button variant="text" sx={{ justifySelf: 'start' }} onClick={remove}>Remove</Button> : <span />}
    </Box>
  );
  const swap = <T,>(list: T[], i: number, change: Partial<T>) => list.map((x, j) => (j === i ? { ...x, ...change } : x));
  return (
    <Stack sx={{ gap: 2, py: 2 }}>
      {periods.map((x, i) => line(periods.length > 1 ? `Hours ${i + 1}` : 'Hours', x, (c) => onChange({ ...plan, periods: swap(periods, i, c) }),
        periods.length > 1 ? () => onChange({ ...plan, periods: periods.filter((_, j) => j !== i) }) : undefined))}
      {breaks.map((x, i) => line(breaks.length > 1 ? `Break ${i + 1}` : 'Break', x, (c) => onChange({ ...plan, breaks: swap(breaks, i, c) }),
        () => onChange({ ...plan, breaks: breaks.filter((_, j) => j !== i) })))}
      <Stack direction="row" sx={{ columnGap: 3, flexWrap: 'wrap' }}>
        <Button variant="text" onClick={() => onChange({ ...plan, periods: [...periods, { ...last, from: last.to, to: last.to < '20:00' ? `${String(Number(last.to.slice(0, 2)) + 2).padStart(2, '0')}${last.to.slice(2)}` : '22:00' }] })}>Add hours</Button>
        <Button variant="text" onClick={() => onChange({ ...plan, breaks: [...breaks, { from: '10:00', to: '10:30' }] })}>Add a break</Button>
        <Button variant="text" onClick={onCopy}>Use for every open day</Button>
      </Stack>
    </Stack>
  );
}
