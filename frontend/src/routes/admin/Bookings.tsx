import { useState } from 'react';
import { Link as RouterLink, useSearchParams } from 'react-router';
import { useQuery } from '@tanstack/react-query';
import { Box, Button, ButtonBase, Typography } from '@mui/material';
import { api } from '../../api/client';
import type { Board, Doctor, PatientRecord, SlotItem, SlotPage } from '../../api/types';
import { SpecialtyIcon } from '../../components/art';
import { Calendar, DateField } from '../../components/Calendar';
import { Empty, ErrorNote, LengthPick, Loading, PageHeader, Row, Rows, Status, TimePill, display } from '../../components/ui';
import { addDays, addMinutes, dayLabel, minuteOf, serverNow, shortWhen, timeIst, todayIst } from '../../time/ist';
import { tokens } from '../../theme';
import { describeSlot, lengthWord, lengthsFor } from '../../words';
import { AppointmentPanel } from './AppointmentPanel';
import { BookTime } from './Board';
import { BookPanel } from './BookPanel';

export interface SpecialtyGroup { id: string; name: string; doctors: Doctor[] }

/** Doctors under their specialties. Doctors without one come last, together. */
export function bySpecialty(doctors: Doctor[]): SpecialtyGroup[] {
  const groups = new Map<string, SpecialtyGroup>();
  for (const d of doctors) {
    const id = d.specialtyId ?? 'none';
    const group = groups.get(id) ?? { id, name: d.specialty ?? 'Other doctors', doctors: [] };
    group.doctors.push(d);
    groups.set(id, group);
  }
  return [...groups.values()].sort((a, b) => Number(a.id === 'none') - Number(b.id === 'none') || a.name.localeCompare(b.name));
}

/**
 * /admin/bookings: the specialty, then the doctor, then how long and when. Each step is in the address, so Back works. A
 * place with one specialty or none starts with its doctors.
 */
export function Bookings() {
  const [params, setParams] = useSearchParams();
  const doctorId = params.get('doctorId') ?? '';
  const doctors = useQuery({ queryKey: ['doctors', ''], queryFn: () => api<Doctor[]>('/doctors') });
  const patientId = params.get('patientId') ?? '';
  const patient = useQuery({ queryKey: ['record', patientId], queryFn: () => api<PatientRecord>(`/patients/${patientId}/record`), enabled: !!patientId }).data?.patient;
  const active = doctors.data?.filter((d) => d.active) ?? [];
  const groups = bySpecialty(active);
  const single = groups.length <= 1;
  const group = single ? groups[0] : groups.find((g) => g.id === params.get('specialty'));
  const doctor = active.find((d) => d.id === doctorId);
  const go = (next: Record<string, string>) => setParams({ ...(patientId ? { patientId } : {}), ...next });
  const title = patient ? `Book for ${patient.alias}` : 'Bookings';

  if (!doctors.data) return doctors.isError ? <ErrorNote error={doctors.error} onRetry={() => doctors.refetch()} /> : <Loading />;
  if (doctor) {
    const home = groups.find((g) => g.doctors.includes(doctor))!;
    return <DoctorTimes key={doctor.id} doctor={doctor} back={single ? 'All doctors' : home.name} onBack={() => go(single ? {} : { specialty: home.id })} patient={patient} />;
  }
  if (group) {
    return (
      <>
        {!single && <Button variant="text" onClick={() => go({})}>All specialties</Button>}
        <Typography variant="h1" sx={{ mt: single ? 0 : 0.5, mb: single ? 1.5 : 5 }}>{single ? title : group.name}</Typography>
        {single && <Typography color="textSecondary" sx={{ fontSize: 17, mb: 5 }}>Choose the doctor.</Typography>}
        <Doctors list={group.doctors} onPick={(d) => go({ doctorId: d.id })} />
      </>
    );
  }
  return (
    <>
      <PageHeader title={title} intro={active.length > 0 && 'Choose the specialty, then the doctor.'} />
      {active.length === 0 && <Empty title="No doctors yet">Add your doctors under <RouterLink to="/admin/clinic">Settings</RouterLink>.</Empty>}
      <Box sx={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(min(100%, 420px), 1fr))', gap: 2.5 }}>
        {groups.map((g) => (
          <ButtonBase key={g.id} onClick={() => go({ specialty: g.id })} sx={{ textAlign: 'left', minHeight: { xs: 160, sm: 220 }, borderRadius: '28px', bgcolor: tokens.celadon2, p: { xs: 3, sm: 4 },
            display: 'flex', flexDirection: 'column', justifyContent: 'space-between', alignItems: 'flex-start', gap: 4, transition: 'background-color .2s, color .2s',
            '&:hover': { bgcolor: tokens.pine, color: '#fff', '& .m': { color: tokens.onPine } }, '&:focus-visible': { outline: `2px solid ${tokens.rose}`, outlineOffset: 3 } }}>
            <SpecialtyIcon bare size={40} name={g.name} />
            <Box component="span">
              <Box component="span" sx={{ ...display, display: 'block', fontSize: 32, lineHeight: 1.15 }}>{g.name}</Box>
              <Box component="span" sx={{ display: 'block', mt: 1.75 }}>{g.doctors.map((d) => d.displayName).join(', ')}</Box>
              <Box component="span" className="m" sx={{ color: tokens.ink2 }}>{g.doctors.length} {g.doctors.length === 1 ? 'doctor' : 'doctors'}</Box>
            </Box>
          </ButtonBase>
        ))}
      </Box>
    </>
  );
}

function Doctors({ list, onPick }: { list: Doctor[]; onPick: (d: Doctor) => void }) {
  const next = useQuery({ queryKey: ['slots', 'next'], queryFn: () => api<{ doctorId: string; startAt: string }[]>('/slots/next') });
  return (
    <Rows label="Doctors">
      {list.map((d) => {
        const at = next.data?.find((n) => n.doctorId === d.id)?.startAt;
        return (
          <Row key={d.id} sx={{ py: 3.5 }}>
            <Box sx={{ flex: '1 1 260px' }}>
              <Typography variant="h2" sx={{ fontSize: 30 }}>{d.displayName}</Typography>
              <Typography color="textSecondary">{[d.specialty, d.location].filter(Boolean).join(', ')}</Typography>
            </Box>
            <Box sx={{ flex: '0 1 220px' }}>{next.data && <><Typography color="textSecondary">Next free time</Typography>{at ? shortWhen(at) : 'None published'}</>}</Box>
            <Button variant="outlined" size="small" onClick={() => onPick(d)} aria-label={`See times of ${d.displayName}`}>See times</Button>
          </Row>
        );
      })}
    </Rows>
  );
}

/** Every free time of the day in the chosen length; a long day comes in more than one page. */
async function freeTimes(query: string): Promise<SlotItem[]> {
  const all: SlotItem[] = [];
  let cursor: string | null = '';
  while (cursor !== null) {
    const page: SlotPage = await api<SlotPage>(`/slots?${query}${cursor ? `&cursor=${encodeURIComponent(cursor)}` : ''}`);
    all.push(...page.items);
    cursor = page.nextCursor;
  }
  return all;
}

function DoctorTimes({ doctor: d, back, onBack, patient }: { doctor: Doctor; back: string; onBack: () => void; patient?: PatientRecord['patient'] }) {
  const [params, setParams] = useSearchParams();
  const today = todayIst();
  const lengths = lengthsFor(d.defaultDurationMinutes);
  const asked = Number(params.get('minutes'));
  const minutes = lengths.includes(asked) ? asked : lengths[0];
  const day = params.get('date') || today;
  const set = (key: string, value: string) => { const next = new URLSearchParams(params); next.set(key, value); setParams(next, { replace: true }); };
  const query = `doctorId=${d.id}&date=${day}&minutes=${minutes}`;
  const free = useQuery({ queryKey: ['slots', 'of', query], queryFn: () => freeTimes(query) });
  const board = useQuery({ queryKey: ['board', day, d.id], queryFn: () => api<Board>(`/admin/board?date=${day}&doctorId=${d.id}`), refetchInterval: 30_000 });
  const [time, setTime] = useState<SlotItem | null>(null);
  const [opened, setOpened] = useState<{ slotId: string; book?: boolean } | null>(null);

  const row = board.data?.doctors[0];
  const items = row?.items ?? [];
  const rows = items.map((it) => ({ it, w: describeSlot(it) })).filter(({ w }) => w.who);
  const times = free.data?.filter((s) => new Date(s.startAt) > serverNow()) ?? [];
  const parts = [{ name: 'Morning', list: times.filter((s) => minuteOf(s.startAt) < 780) }, { name: 'Afternoon', list: times.filter((s) => minuteOf(s.startAt) >= 780) }].filter((p) => p.list.length);
  const none = day < today ? 'This day has passed.' : items.length === 0 ? `${d.displayName} has no hours on this day.`
    : items.every((it) => it.slotStatus === 'BLOCKED') ? `${d.displayName} has time off on this day.` : `No free time for ${lengthWord(minutes)} on this day. Try ${minutes > lengths[0] ? 'a shorter visit or ' : ''}another day.`;
  const opening = opened && items.find((it) => it.slotId === opened.slotId);
  const pickDay = (v: string) => set('date', v);

  return (
    <>
      <Button variant="text" onClick={onBack}>{back}</Button>
      <Typography variant="h1" sx={{ mt: 0.5 }}>{d.displayName}</Typography>
      <Typography color="textSecondary" sx={{ mt: 1.5, mb: 5, fontSize: 17 }}>{patient ? `Booking for ${patient.alias}` : [d.specialty, d.location].filter(Boolean).join(', ')}</Typography>
      <Box sx={{ display: 'grid', gridTemplateColumns: { xs: 'minmax(0, 1fr)', md: 'minmax(0, 1fr) 378px' }, gap: { xs: 6, md: 8, lg: 11 }, alignItems: 'start' }}>
        <Box component="section">
          <LengthPick value={minutes} options={lengths} onChange={(n) => set('minutes', String(n))} />
          <Box sx={{ display: { md: 'none' }, mt: 3.5 }}><DateField label="Day" value={day} onPick={pickDay} /></Box>
          <Box aria-live="polite">
            <Typography variant="h2" sx={{ fontSize: 32, mt: 5.5 }}>{day === today && 'Today, '}{dayLabel(day)}</Typography>
            <ErrorNote error={free.error ?? board.error} onRetry={() => { free.refetch(); board.refetch(); }} />
            {(free.isLoading || board.isLoading) && <Loading label="Loading times" />}
            {free.data && board.data && (times.length > 0 ? <>
              <Typography color="textSecondary" sx={{ mt: 0.75 }}>{times.length} free {times.length === 1 ? 'time' : 'times'} for {lengthWord(minutes)}</Typography>
              {parts.map((p) => (
                <Box key={p.name}>
                  <Typography variant="h3" sx={{ mt: 3.5, mb: 1.75 }}>{p.name}</Typography>
                  <Box sx={{ display: 'flex', flexWrap: 'wrap', gap: 1.5 }}>
                    {p.list.map((s) => {
                      const until = timeIst(addMinutes(s.startAt, minutes).toISOString());
                      return <TimePill key={s.id} time={minutes === lengths[0] ? timeIst(s.startAt) : `${timeIst(s.startAt)} to ${until}`} onClick={() => setTime(s)}
                        label={`Book ${timeIst(s.startAt)} to ${until} with ${d.displayName}`} />;
                    })}
                  </Box>
                </Box>
              ))}
            </> : <>
              <Typography color="textSecondary" sx={{ mt: 1.5, maxWidth: '52ch' }}>{none}</Typography>
              <Box sx={{ mt: 3, display: 'flex', flexWrap: 'wrap', gap: 1.5, columnGap: 3 }}>
                <Button variant="outlined" onClick={() => pickDay(day < today ? today : addDays(day, 1))}>{day < today ? 'See today' : 'See the next day'}</Button>
                {day >= today && <Button variant="text" component={RouterLink} to={`/admin/board?date=${day}`}>Put them on the waiting list</Button>}
              </Box>
            </>)}
          </Box>
          {rows.length > 0 && (
            <Box sx={{ mt: 7 }}>
              <Typography variant="h3" component="h2" sx={{ mb: 1 }}>Appointments</Typography>
              <Rows label="Appointments">
                {rows.map(({ it, w }) => (
                  <Row key={it.slotId} sx={{ p: 0 }}>
                    <ButtonBase onClick={() => setOpened({ slotId: it.slotId })} sx={{ width: '100%', minHeight: 64, display: 'flex', gap: 2.5, justifyContent: 'flex-start', textAlign: 'left',
                      '&:hover .t': { textDecoration: 'underline', textUnderlineOffset: 5, textDecorationThickness: 1 }, '&:focus-visible': { outline: `2px solid ${tokens.rose}`, outlineOffset: 3 } }}>
                      <Box component="span" sx={{ width: { xs: 48, sm: 124 }, flex: 'none' }}>{timeIst(it.startAt)}<Box component="span" sx={{ display: { xs: 'none', sm: 'inline' } }}> to {timeIst(it.endAt)}</Box></Box>
                      <Box component="span" sx={{ flex: 1, fontSize: 18 }}><span className="t">{w.who}</span>
                        {w.note && <Box component="span" sx={{ display: 'block', fontSize: 14, color: tokens.rose }}>{w.note}</Box>}</Box>
                      <Status word={[w.state, w.tone]} />
                    </ButtonBase>
                  </Row>
                ))}
              </Rows>
            </Box>
          )}
        </Box>
        <Box component="aside" sx={{ display: { xs: 'none', md: 'block' }, bgcolor: tokens.paper, borderRadius: '28px' }}><Calendar value={day} onPick={pickDay} /></Box>
      </Box>
      {time && <BookPanel key={time.id} slotId={time.id} startAt={time.startAt} minutes={minutes} doctorName={d.displayName} patient={patient} onClose={() => setTime(null)} />}
      {row && opening && (opened.book ? <BookTime doctor={row} item={opening} onClose={() => setOpened(null)} />
        : <AppointmentPanel key={opening.slotId} item={opening} doctorId={d.id} doctorName={d.displayName} dayName={day === today ? 'Today' : dayLabel(day)} onClose={() => setOpened(null)}
          onBook={() => setOpened({ ...opened, book: true })} />)}
    </>
  );
}
