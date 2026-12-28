import { useState } from 'react';
import { Link as RouterLink, useSearchParams } from 'react-router';
import { useQuery } from '@tanstack/react-query';
import { Box, Button, Stack, Typography } from '@mui/material';
import { api } from '../../api/client';
import type { Board as BoardData, BoardItem, Vacancy, WaitEntry } from '../../api/types';
import { DateField } from '../../components/Calendar';
import { Empty, ErrorNote, Loading, PageHeader, Pick } from '../../components/ui';
import { dayLabel, minuteOf, serverNow, timeIst, todayIst } from '../../time/ist';
import { tokens } from '../../theme';
import { describeSlot, firstName, whenWord, type SlotLook } from '../../words';
import { AppointmentPanel } from './AppointmentPanel';
import { BookPanel } from './BookPanel';
import { DeskTabs } from './DeskTabs';
import { WaitingListPanel, useWaiting } from './WaitingList';
import { lengthsFrom, timeLine } from './day';

type Doctor = BoardData['doctors'][number];

const LOOK: Record<SlotLook, object> = {
  free: { border: '1px solid #B9CAC0' },
  booked: { bgcolor: tokens.celadon, border: `1px solid ${tokens.celadon}` },
  done: { bgcolor: tokens.celadon2, border: `1px solid ${tokens.celadon2}`, color: tokens.ink2 },
  canc: { bgcolor: tokens.paper, border: `1px solid ${tokens.rose}`, color: tokens.rose },
  asked: { bgcolor: tokens.rose2, border: `1px dashed ${tokens.rose}`, color: tokens.rose },
  off: { border: '1px solid transparent', background: `repeating-linear-gradient(135deg, ${tokens.edge} 0 1px, transparent 1px 7px)`, color: tokens.ink2 },
};
const LEGEND: [SlotLook, string][] = [['booked', 'Scheduled'], ['done', 'Completed'], ['canc', 'Cancelled'], ['asked', 'Asked, no answer yet'], ['free', 'Free'], ['off', 'Time off']];
const NAME = 132;
const WAIT = 216;

/** What was chosen on the day: an appointment to open, a free time to book, or a doctor's waiting list. */
type Picked = { doctorId: string; slotId?: string; book?: boolean };

/**
 * /admin/board (F31, F22, F23): the hospital's day on one time line, a lane per doctor, with that doctor's own waiting
 * list on the right. Appointments read as scheduled, completed or cancelled.
 */
export function Board() {
  const [params, setParams] = useSearchParams();
  const today = todayIst();
  const date = params.get('date') || today;
  const specialty = params.get('specialty') ?? '';
  const board = useQuery({ queryKey: ['board', date], queryFn: () => api<BoardData>(`/admin/board?date=${date}`), refetchInterval: 30_000 });
  const vacancies = useQuery({ queryKey: ['vacancies'], queryFn: () => api<{ items: Vacancy[] }>('/admin/vacancies') });
  const waitingFor = useWaiting(date);
  const [picked, setPicked] = useState<Picked | null>(null);
  const set = (key: string, value: string) => {
    const next = new URLSearchParams(params);
    if (value) next.set(key, value); else next.delete(key);
    setParams(next, { replace: true });
  };

  const doctors = board.data?.doctors ?? [];
  const names = [...new Set(doctors.map((d) => d.specialty).filter((s) => s !== null))];
  const shown = doctors.filter((d) => !specialty || d.specialty === specialty);
  const line = timeLine(shown.flatMap((d) => d.items));
  const nowIso = serverNow().toISOString();
  const now = minuteOf(nowIso);
  const showNow = date === today && now >= line.hours[0].hour * 60 && now <= line.hours.at(-1)!.hour * 60;
  const canFill = new Set(vacancies.data?.items.filter((v) => v.waiting > 0).map((v) => v.id));
  const dayName = date === today ? 'Today' : dayLabel(date);

  const doctor = picked && doctors.find((d) => d.doctorId === picked.doctorId);
  const item = doctor?.items.find((it) => it.slotId === picked?.slotId);
  const close = () => setPicked(null);

  return (
    <>
      <PageHeader tight title="Front desk" actions={<>
        {names.length > 1 && <Box sx={{ width: 184 }}><Pick label="Specialty" value={specialty} onChange={(v) => set('specialty', v)}
          options={[['', 'Every specialty'], ...names.map((n): [string, string] => [n, n])]} /></Box>}
        <Box sx={{ width: 216 }}><DateField label="Day" value={date} onPick={(d) => set('date', d === today ? '' : d)} /></Box>
        <Button component={RouterLink} to="/admin/bookings" variant="contained">Book an appointment</Button>
      </>} />
      <DeskTabs />
      <ErrorNote error={board.error} onRetry={() => board.refetch()} />
      {board.isLoading && <Loading />}
      {board.data && doctors.length === 0 && <Empty title="No doctors yet">Add your doctors under <RouterLink to="/admin/clinic">Settings</RouterLink>.</Empty>}
      {shown.length > 0 && (
        <>
          <Box sx={{ overflowX: 'auto', mx: -1, px: 1, pb: 3.5 }}>
            <Box sx={{ minWidth: Math.max(1080, NAME + WAIT + line.units * 1.95), position: 'relative' }}>
              <Box sx={{ display: 'flex', height: 28, fontSize: 14, color: tokens.ink2 }}>
                <Box sx={{ width: NAME, flex: 'none' }} />
                <Box aria-hidden="true" sx={{ flex: 1, position: 'relative' }}>
                  {line.hours.map(({ hour, edge }, i) => (
                    <Box key={i} component="span" sx={{ position: 'absolute', left: `${edge === 'end' ? line.at(hour * 60 - 0.01) : line.at(hour * 60)}%`,
                      transform: `translateX(${edge === 'start' ? '0' : edge === 'end' ? '-100%' : '-50%'})` }}>{String(hour).padStart(2, '0')}:00</Box>
                  ))}
                </Box>
                <Box sx={{ width: WAIT, flex: 'none', boxSizing: 'border-box', pl: 5 }}>Waiting list</Box>
              </Box>
              {shown.map((d) => (
                <Lane key={d.doctorId} doctor={d} at={line.at} hours={line.hours} waiting={waitingFor(d.doctorId)} canFill={canFill} onPick={setPicked} />
              ))}
              {showNow && (
                <Box aria-hidden="true" sx={{ position: 'absolute', top: 26, bottom: -22, left: `calc(${NAME}px + (100% - ${NAME + WAIT}px) * ${line.at(now) / 100})`, width: '1.5px', bgcolor: tokens.rose, pointerEvents: 'none' }}>
                  <Box component="span" sx={{ position: 'absolute', bottom: -6, left: '50%', transform: 'translateX(-50%)', bgcolor: tokens.rose, color: '#fff', fontSize: 13,
                    borderRadius: 99, px: 1.5, py: 0.25, whiteSpace: 'nowrap' }}>Now, {timeIst(nowIso)}</Box>
                </Box>
              )}
            </Box>
          </Box>
          <Stack direction="row" sx={{ flexWrap: 'wrap', gap: '12px 28px', mt: 3, fontSize: 14, color: tokens.ink2 }}>
            {LEGEND.map(([look, label]) => (
              <Box key={look} component="span" sx={{ display: 'inline-flex', alignItems: 'center', gap: 1 }}>
                <Box component="span" sx={{ width: 24, height: 18, borderRadius: '5px', boxSizing: 'border-box', ...LOOK[look] }} />{label}
              </Box>
            ))}
          </Stack>
        </>
      )}
      {doctor && !picked.slotId && <WaitingListPanel doctorId={doctor.doctorId} doctorName={doctor.doctorName} day={date} entries={waitingFor(doctor.doctorId)} onClose={close} />}
      {doctor && item && (picked.book
        ? <BookTime doctor={doctor} item={item} onClose={close} />
        : <AppointmentPanel key={item.slotId} item={item} doctorId={doctor.doctorId} doctorName={doctor.doctorName} dayName={dayName} onClose={close}
          onBook={() => setPicked({ ...picked, book: true })} />)}
    </>
  );
}

/** Booking from the day itself. A cancelled time keeps its length; from a free time, longer visits are offered while they fit. */
export function BookTime({ doctor, item, onClose }: { doctor: Doctor; item: BoardItem; onClose: () => void }) {
  const own = (Date.parse(item.endAt) - Date.parse(item.startAt)) / 60_000;
  const lengths = item.slotStatus === 'AVAILABLE' ? lengthsFrom(doctor.items, item) : [own];
  return <BookPanel slotId={item.slotId} startAt={item.startAt} minutes={lengths[0]} lengths={lengths} doctorName={doctor.doctorName} onClose={onClose} />;
}

function Lane({ doctor: d, at, hours, waiting, canFill, onPick }: {
  doctor: Doctor; at: (minute: number) => number; hours: { hour: number }[]; waiting: WaitEntry[]; canFill: Set<string>; onPick: (p: Picked) => void;
}) {
  const allOff = d.items.length > 0 && d.items.every((it) => it.slotStatus === 'BLOCKED' && !it.visit);
  const closed = d.items.length === 0 ? 'No hours on this day.' : allOff ? 'Time off.' : '';
  const many = waiting.length > 3;
  return (
    <Box component="section" aria-label={d.doctorName} sx={{ display: 'flex', borderTop: `1px solid ${tokens.line}` }}>
      <Box sx={{ width: NAME, flex: 'none', pt: 2, pr: 1.5, boxSizing: 'border-box', position: 'sticky', left: -8, zIndex: 2, bgcolor: tokens.mist }}>
        <Typography variant="h3" component="h2">{d.doctorName}</Typography>
        <Typography variant="body2" color="textSecondary">{d.specialty}</Typography>
      </Box>
      <Box sx={{ flex: 1, position: 'relative', minHeight: 104 }}>
        {hours.map(({ hour }, i) => <Box key={i} component="span" aria-hidden="true" sx={{ position: 'absolute', top: 0, bottom: 0, left: `${at(hour * 60 - (hours[i + 1]?.hour === hour + 1 ? 0 : 0.01))}%`, width: '1px', bgcolor: tokens.line }} />)}
        {closed && <Typography color="textSecondary" sx={{ position: 'relative', px: 2, py: 3.75 }}>{closed}</Typography>}
        {!closed && d.items.map((it) => {
          const w = describeSlot(it);
          const past = new Date(it.startAt) <= serverNow();
          if (w.look === 'free' && past) return null;
          const left = at(minuteOf(it.startAt));
          const width = at(minuteOf(it.endAt, true) - 0.01) - left;
          const fill = w.look === 'canc' && !!it.vacancy && canFill.has(it.vacancy.id);
          const name = w.look === 'asked' && it.reservation ? it.reservation.patientAlias : w.who;
          const place = { position: 'absolute', top: 8, bottom: 8, left: `calc(${left}% + 3px)`, width: `calc(${width}% - 6px)`, borderRadius: '8px', boxSizing: 'border-box', ...LOOK[w.look] };
          if (w.look === 'off') return <Box key={it.slotId} role="img" aria-label={`${timeIst(it.startAt)} to ${timeIst(it.endAt)}, ${w.state.toLowerCase()}`} sx={place} />;
          return (
            <Box key={it.slotId} component="button" type="button" onClick={() => onPick({ doctorId: d.doctorId, slotId: it.slotId, book: w.look === 'free' })}
              aria-label={[`${timeIst(it.startAt)} to ${timeIst(it.endAt)} ${d.doctorName}`, w.who, w.state, w.note].filter(Boolean).join(', ')}
              sx={{ background: 'transparent', color: tokens.ink, font: 'inherit', fontSize: 13.5, lineHeight: 1.2, p: '7px 6px', textAlign: 'left', cursor: 'pointer', overflow: 'hidden',
                display: 'flex', flexDirection: 'column', justifyContent: 'space-between', ...place, '&:hover': { borderColor: tokens.ink },
                '&:focus-visible': { outline: `2px solid ${tokens.rose}`, outlineOffset: 2, zIndex: 1 } }}>
              <Box component="span" sx={{ fontWeight: 500, whiteSpace: 'nowrap', overflow: 'hidden', textOverflow: 'ellipsis', maxWidth: '100%',
                textDecoration: w.look === 'canc' ? 'line-through' : 'none' }}>{firstName(name)}</Box>
              {(fill || (w.look === 'asked' && it.reservation?.kind === 'OFFER')) && (
                <Box component="span" sx={{ alignSelf: 'stretch', mx: '-2px', fontSize: 11, bgcolor: tokens.rose, color: '#fff', borderRadius: 99, py: '1px', textAlign: 'center' }}>{fill ? 'Fill' : 'Asked'}</Box>
              )}
            </Box>
          );
        })}
      </Box>
      <Box sx={{ width: WAIT, flex: 'none', boxSizing: 'border-box', p: '8px 0 8px 24px' }}>
        <Box component="button" type="button" aria-label={`Waiting list for ${d.doctorName}`} onClick={() => onPick({ doctorId: d.doctorId })}
          sx={{ font: 'inherit', fontSize: 15, width: '100%', minHeight: 88, textAlign: 'left', border: 0, borderRadius: '14px', bgcolor: tokens.celadon2, color: tokens.ink, p: '9px 14px',
            cursor: 'pointer', display: 'flex', flexDirection: 'column', justifyContent: 'center', gap: '1px', '&:hover': { bgcolor: tokens.celadon },
            '&:focus-visible': { outline: `2px solid ${tokens.rose}`, outlineOffset: 2 } }}>
          {waiting.length === 0 && <Box component="span" sx={{ color: tokens.ink2 }}>Nobody waiting</Box>}
          {(many ? waiting.slice(0, 2) : waiting).map((e) => (
            <Box key={e.id} component="span" sx={{ display: 'flex', width: '100%', justifyContent: 'space-between', gap: 1.25 }}>
              <span>{firstName(e.patientAlias)}</span>
              <Box component="span" sx={{ fontSize: 14, color: e.pendingOfferId ? tokens.rose : tokens.ink2 }}>{e.pendingOfferId ? 'Asked' : whenWord(e.localWindows)}</Box>
            </Box>
          ))}
          {many && <span>{waiting.length - 2} more</span>}
        </Box>
      </Box>
    </Box>
  );
}
