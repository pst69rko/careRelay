import { useState, type ReactNode } from 'react';
import { Link as RouterLink, useSearchParams } from 'react-router';
import { useQuery } from '@tanstack/react-query';
import { Alert, Box, Button, Link, Stack, Typography } from '@mui/material';
import { api } from '../../api/client';
import type { Board as BoardData, BoardItem, WalkIn } from '../../api/types';
import { useAction } from '../../api/useAction';
import { DateField } from '../../components/Calendar';
import { say } from '../../components/toast';
import { Empty, ErrorNote, Loading, PageHeader, SectionTabs, SidePanel, display, errorText } from '../../components/ui';
import { serverNow, timeIst, todayIst } from '../../time/ist';
import { tokens } from '../../theme';
import { BookPanel } from './BookPanel';
import { bookedBy, contactBy, describeSlot, type SlotLook } from '../../words';

const LOOK: Record<SlotLook, object> = {
  free: { border: '1px solid #B9CAC0' },
  booked: { bgcolor: tokens.celadon, border: `1px solid ${tokens.celadon}` },
  in: { bgcolor: tokens.pine, border: `1px solid ${tokens.pine}`, color: '#fff' },
  done: { bgcolor: tokens.celadon2, border: `1px solid ${tokens.celadon2}`, color: tokens.ink2 },
  hold: { bgcolor: tokens.rose2, border: `1px dashed ${tokens.rose}`, color: tokens.rose },
  review: { bgcolor: tokens.paper, border: `1px dashed ${tokens.ink}` },
  off: { border: '1px solid transparent', background: `repeating-linear-gradient(135deg, ${tokens.edge} 0 1px, transparent 1px 7px)`, color: tokens.ink2 },
};
const LEGEND: [SlotLook, string][] = [['free', 'Free'], ['booked', 'Booked'], ['in', 'Arrived or being seen'], ['hold', 'Held or offered'],
  ['review', 'Waiting for you'], ['off', 'Blocked']];
const NAME = 132;

const minuteOf = (iso: string) => Number(timeIst(iso).slice(0, 2)) * 60 + Number(timeIst(iso).slice(3));
const hourLabel = (h: number) => `${String(h).padStart(2, '0')}:00`;

export function DeskTabs() {
  const queue = useQuery({ queryKey: ['walkins'], queryFn: () => api<{ items: WalkIn[] }>('/admin/walkins') });
  return <SectionTabs items={[{ to: '/admin/board', label: 'Today' },
    { to: '/admin/walkins', label: 'Walk-ins', count: queue.data?.items.filter((w) => w.status === 'WAITING').length },
    { to: '/admin/whatsapp', label: 'WhatsApp' }]} />;
}

/** What needs a person, as one sentence with links. Says so when nothing does. */
function WaitingOnYou({ board }: { board: BoardData }) {
  const parts = ([[board.openTasks, 'call', 'calls', '/admin/tasks'], [board.openCases, 'visit to rebook', 'visits to rebook', '/admin/cases'],
    [board.reviewVacancies, 'freed time', 'freed times', '/admin/vacancies']] as [number, string, string, string][]).filter(([n]) => n > 0);
  if (parts.length === 0) return <>Nothing is waiting on you.</>;
  return (
    <>
      Waiting on you: {parts.map(([n, one, many, to], i): ReactNode => [
        i > 0 && (i === parts.length - 1 ? ' and ' : ', '),
        <Link key={to} component={RouterLink} to={to}>{n} {n === 1 ? one : many}</Link>,
      ])}.
    </>
  );
}

/**
 * /admin/board (F31, F22, F23): the clinic's day on one time line, a lane per doctor. Choosing a time opens what can be
 * done with it now: check in, undo, no-show, left unseen, or where a freed time should go.
 */
export function Board() {
  const [params, setParams] = useSearchParams();
  const today = todayIst();
  const date = params.get('date') || today;
  const board = useQuery({ queryKey: ['board', date], queryFn: () => api<BoardData>(`/admin/board?date=${date}`), refetchInterval: 60_000 });
  const [picked, setPicked] = useState<{ slotId: string; doctorName: string } | null>(null);
  const all = board.data?.doctors.flatMap((d) => d.items) ?? [];
  const sel = picked && all.find((it) => it.slotId === picked.slotId);

  const first = Math.min(9, ...all.map((it) => Math.floor(minuteOf(it.startAt) / 60)));
  const last = Math.max(17, ...all.map((it) => Math.ceil((minuteOf(it.endAt) || 1440) / 60)));
  const at = (minute: number) => ((minute - first * 60) / ((last - first) * 60)) * 100;
  const hours = Array.from({ length: last - first + 1 }, (_, i) => first + i);
  const nowIso = serverNow().toISOString();
  const now = at(minuteOf(nowIso));

  return (
    <>
      <PageHeader tight title="Front desk" actions={<>
        <Box sx={{ width: 230 }}><DateField label="Day" value={date} onPick={(d) => setParams(d === today ? {} : { date: d }, { replace: true })} /></Box>
        <Button component={RouterLink} to="/find" variant="contained">Book for a patient</Button>
      </>} />
      <DeskTabs />
      <ErrorNote error={board.error} onRetry={() => board.refetch()} />
      {board.isLoading && <Loading />}
      {board.data && (
        <>
          <Typography sx={{ fontSize: 18, mb: 4.5 }}><WaitingOnYou board={board.data} /></Typography>
          {all.length === 0 ? <Empty title="No clinic hours on this day">Choose another day, or publish hours under Schedules.</Empty> : (
            <Box sx={{ overflowX: 'auto', mx: -1, px: 1, pb: 3.5 }}>
              <Box sx={{ minWidth: Math.max(1080, NAME + (last - first) * 118), position: 'relative' }}>
                <Box aria-hidden="true" sx={{ position: 'relative', height: 28, ml: `${NAME}px` }}>
                  {hours.map((h, i) => (
                    <Box key={h} component="span" sx={{ position: 'absolute', left: `${at(h * 60)}%`, fontSize: 14, color: tokens.ink2,
                      transform: `translateX(${i === 0 ? '0' : i === hours.length - 1 ? '-100%' : '-50%'})` }}>{hourLabel(h)}</Box>
                  ))}
                </Box>
                {board.data.doctors.map((d) => {
                  const free = d.items.filter((it) => it.slotStatus === 'AVAILABLE').length;
                  return (
                    <Box key={d.doctorId} component="section" aria-label={d.doctorName} sx={{ display: 'flex', borderTop: `1px solid ${tokens.line}` }}>
                      <Box sx={{ width: NAME, flex: 'none', pt: 2.25, pr: 1.5, boxSizing: 'border-box', position: 'sticky', left: -8, zIndex: 2, bgcolor: tokens.mist }}>
                        <Typography variant="h3" component="h2">{d.doctorName}</Typography>
                        <Typography variant="body2" color="textSecondary">{d.items.length === 0 ? 'Not in' : `${free} free`}</Typography>
                      </Box>
                      <Box sx={{ flex: 1, position: 'relative', height: 112 }}>
                        {hours.map((h) => <Box key={h} component="span" aria-hidden="true" sx={{ position: 'absolute', top: 0, bottom: 0, left: `${at(h * 60)}%`, width: '1px', bgcolor: tokens.line }} />)}
                        {d.items.map((it) => {
                          const w = describeSlot(it, timeIst);
                          const left = at(minuteOf(it.startAt));
                          const width = at(minuteOf(it.endAt) || 1440) - left;
                          return (
                            <Box key={it.slotId} component="button" type="button" onClick={() => setPicked({ slotId: it.slotId, doctorName: d.doctorName })}
                              aria-label={[`${timeIst(it.startAt)} ${d.doctorName}`, w.who, w.state].filter(Boolean).join(', ')}
                              sx={{ position: 'absolute', top: 8, bottom: 8, left: `calc(${left}% + 3px)`, width: `calc(${width}% - 6px)`, borderRadius: '8px', background: 'transparent',
                                color: tokens.ink, font: 'inherit', fontSize: 14, lineHeight: 1.2, p: '8px 9px', textAlign: 'left', cursor: 'pointer', overflow: 'hidden',
                                display: 'flex', flexDirection: 'column', justifyContent: 'space-between', boxSizing: 'border-box', ...LOOK[w.look], '&:hover': { borderColor: tokens.ink },
                                '&:focus-visible': { outline: `2px solid ${tokens.rose}`, outlineOffset: 2, zIndex: 1 } }}>
                              <Box component="span" sx={{ fontWeight: 500 }}>{it.visit || it.reservation ? w.who : ''}</Box>
                              <Box component="span" sx={{ fontSize: 12.5 }}>{w.short}</Box>
                            </Box>
                          );
                        })}
                      </Box>
                    </Box>
                  );
                })}
                {date === today && now >= 0 && now <= 100 && (
                  <Box aria-hidden="true" sx={{ position: 'absolute', top: 26, bottom: -22, left: `calc(${NAME}px + (100% - ${NAME}px) * ${now / 100})`, width: '1.5px', bgcolor: tokens.rose, pointerEvents: 'none' }}>
                    <Box component="span" sx={{ position: 'absolute', bottom: -6, left: '50%', transform: 'translateX(-50%)', bgcolor: tokens.rose, color: '#fff', fontSize: 13,
                      borderRadius: 99, px: 1.5, py: 0.25, whiteSpace: 'nowrap' }}>Now, {timeIst(nowIso)}</Box>
                  </Box>
                )}
              </Box>
            </Box>
          )}
          {all.length > 0 && (
            <Stack direction="row" sx={{ flexWrap: 'wrap', gap: '12px 28px', mt: 3, fontSize: 14, color: tokens.ink2 }}>
              {LEGEND.map(([look, label]) => (
                <Box key={look} component="span" sx={{ display: 'inline-flex', alignItems: 'center', gap: 1 }}>
                  <Box component="span" sx={{ width: 22, height: 16, borderRadius: '4px', boxSizing: 'border-box', ...LOOK[look] }} />{label}
                </Box>
              ))}
            </Stack>
          )}
        </>
      )}
      {sel && picked && <SlotPanel key={sel.slotId} item={sel} doctorName={picked.doctorName} date={date} onClose={() => setPicked(null)} />}
    </>
  );
}

function SlotPanel({ item, doctorName, date, onClose }: { item: BoardItem; doctorName: string; date: string; onClose: () => void }) {
  const [leaving, setLeaving] = useState(false);
  const [booking, setBooking] = useState(false);
  const act = useAction({ invalidate: [['board'], ['vacancies'], ['slots']], onSuccess: onClose });
  const { visit: v, reservation: r, vacancy, flags } = item;
  const w = describeSlot(item, timeIst);
  const move = (targetState: string, done: string) => v && act.mutate(
    { path: `/appointments/${v.id}/transition`, json: { targetState, version: v.version } }, { onSuccess: () => say(done) });
  const release = (target: string, done: string) => vacancy && act.mutate(
    { path: `/admin/vacancies/${vacancy.id}/release`, json: { target } }, { onSuccess: () => say(done) });

  const sub = v ? `Reference ${v.referenceCode}, ${bookedBy(v.bookingChannel)}`
    : r ? `${r.kind === 'OFFER' ? `Offered by ${contactBy(r.channel)}, reply` : r.kind === 'PROPOSAL' ? 'A new time suggested by the clinic, reply' : 'Choosing this time now, held'} by ${timeIst(r.expiresAt)}`
      : item.slotStatus === 'REVIEW' && vacancy?.reviewDueAt ? `Opens to everyone at ${timeIst(vacancy.reviewDueAt)} if nobody decides` : '';
  const early = v?.status === 'BOOKED' && !flags.includes('CHECKIN_OPEN') && !flags.includes('OUTCOME_UNKNOWN') && item.slotStatus !== 'BLOCKED';

  if (booking) return <BookPanel slotId={item.slotId} startAt={item.startAt} doctorName={doctorName} onClose={onClose} />;
  return (
    <SidePanel title={`${timeIst(item.startAt)} with ${doctorName}`} onClose={onClose}>
      <Typography component="p" sx={{ ...display, fontSize: 28, mt: 3 }}>{w.who || w.state}</Typography>
      {v?.purpose && <Typography sx={{ mt: 1, fontSize: 18 }}>{v.purpose}</Typography>}
      {w.who && <Typography sx={{ mt: 1 }}>{w.state}</Typography>}
      {sub && <Typography color="textSecondary" sx={{ mt: 0.5 }}>{sub}</Typography>}
      {act.isError && <Alert severity="error" sx={{ mt: 2 }}>{errorText(act.error)}</Alert>}
      {leaving ? (
        <Box sx={{ mt: 4 }}>
          <Typography variant="h3">Patient left without being seen?</Typography>
          <Typography color="textSecondary" sx={{ mt: 1, mb: 2.5 }}>This closes the visit as left before being seen.</Typography>
          <Stack direction="row" sx={{ gap: 1.5, flexWrap: 'wrap' }}>
            <Button variant="contained" color="error" disabled={act.isPending} onClick={() => move('LEFT_UNSEEN', 'Recorded as left without being seen.')}>Record that they left</Button>
            <Button variant="outlined" onClick={() => setLeaving(false)}>Go back</Button>
          </Stack>
        </Box>
      ) : (
        <Stack sx={{ gap: 1.25, mt: 4 }}>
          {v?.status === 'BOOKED' && flags.includes('CHECKIN_OPEN') && <Button variant="contained" disabled={act.isPending} onClick={() => move('CHECKED_IN', `${v.patientAlias} is checked in.`)}>Check in</Button>}
          {v?.status === 'BOOKED' && flags.includes('OUTCOME_UNKNOWN') && <Button variant="contained" color="error" disabled={act.isPending} onClick={() => move('NO_SHOW', 'Recorded as a no-show.')}>Record no-show</Button>}
          {v?.status === 'CHECKED_IN' && <>
            <Button variant="outlined" disabled={act.isPending} onClick={() => move('BOOKED', 'Check-in undone.')}>Undo check-in</Button>
            <Button variant="outlined" onClick={() => setLeaving(true)}>Left without being seen</Button>
          </>}
          {item.slotStatus === 'REVIEW' && vacancy && <>
            <Button variant="contained" disabled={act.isPending} onClick={() => release('WAITLIST', 'Offered to the waiting list.')}>Offer to the waiting list</Button>
            <Button variant="outlined" disabled={act.isPending} onClick={() => release('PUBLIC', 'The time is open to everyone.')}>Open to everyone</Button>
          </>}
          {v && item.slotStatus === 'BLOCKED' && v.status === 'BOOKED' && <Button variant="contained" component={RouterLink} to="/admin/cases">Find a new time</Button>}
          {v && <Button variant="outlined" component={RouterLink} to={`/visits/${v.id}?date=${date}`}>Open visit</Button>}
          {v && <Button variant="outlined" component={RouterLink} to={`/admin/patients/${v.patientId}`}>History and bills</Button>}
          {early && <Typography variant="body2" color="textSecondary" sx={{ mt: 1 }}>Check-in opens 30 minutes before the start.</Typography>}
          {item.slotStatus === 'AVAILABLE' && !v && new Date(item.startAt) > serverNow()
            && <Button variant="contained" onClick={() => setBooking(true)}>Book for a patient</Button>}
        </Stack>
      )}
    </SidePanel>
  );
}
