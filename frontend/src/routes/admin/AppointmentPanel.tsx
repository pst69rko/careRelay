import { useState } from 'react';
import { Link as RouterLink } from 'react-router';
import { useQuery } from '@tanstack/react-query';
import { Alert, Box, Button, FormControlLabel, Radio, RadioGroup, Stack, Typography } from '@mui/material';
import { api } from '../../api/client';
import type { BoardItem, Bubble, Chat, PatientRecord, Refill } from '../../api/types';
import { useAction } from '../../api/useAction';
import { say } from '../../components/toast';
import { Choices, ErrorNote, Loading, SidePanel, Status, TimeLeft, errorText } from '../../components/ui';
import { addMinutes, serverNow, timeIst } from '../../time/ist';
import { tokens } from '../../theme';
import { CANCEL_REASONS, describeSlot, firstName, isActive, whenWord } from '../../words';

/** Everything that changes when an appointment does. */
export const AFTER_VISIT = [['board'], ['vacancies'], ['slots'], ['waitlist'], ['visit'], ['record'], ['candidates'], ['chats'], ['chat']];

export interface ActiveVisit { id: string; status: string; version: number; startAt: string; doctorId: string; doctorName: string; patientId: string; patientName: string }

/**
 * One appointment on the front desk or in Bookings: mark it completed, move it, cancel it, and after a cancellation choose
 * who gets the time.
 */
export function AppointmentPanel({ item, doctorId, doctorName, dayName, onBook, onClose }: {
  item: BoardItem; doctorId: string; doctorName: string; dayName: string; onBook: () => void; onClose: () => void;
}) {
  const v = item.visit;
  const w = describeSlot(item);
  const vacancy = item.vacancy && ['RECOVERY', 'REVIEW', 'PUBLIC'].includes(item.vacancy.status) && new Date(item.startAt) > serverNow() ? item.vacancy : null;
  const open = v && isActive(v.status) && item.slotStatus !== 'BLOCKED';
  return (
    <SidePanel title={`${timeIst(item.startAt)} to ${timeIst(item.endAt)}`} onClose={onClose}>
      <Typography color="textSecondary" sx={{ mt: 0.75 }}>{dayName} with {doctorName}</Typography>
      <Typography component="p" sx={{ mt: 3, fontSize: 21 }}>{w.who}</Typography>
      {v?.purpose && <Typography color="textSecondary">{v.purpose}</Typography>}
      <Box sx={{ mt: 1.75 }}><Status word={[w.state, w.tone]} /></Box>
      {open && <VisitActions visit={{ ...v, startAt: item.startAt, doctorId, doctorName, patientName: v.patientAlias }} />}
      {v && w.note === 'Needs a new time' && <>
        <Typography color="textSecondary" sx={{ mt: 1.75 }}>The hospital could not keep this time.</Typography>
        <Button variant="contained" fullWidth component={RouterLink} to="/admin/cases" sx={{ mt: 3 }}>Find a new time</Button>
      </>}
      {v?.status === 'COMPLETED' && <Button variant="outlined" fullWidth component={RouterLink} to={`/admin/patients/${v.patientId}`} sx={{ mt: 3.5 }}>Add a report or a bill</Button>}
      {!open && vacancy && <RefillTime vacancyId={vacancy.id} doctorName={doctorName} onBook={onBook} />}
    </SidePanel>
  );
}

/** What the administrator can do with a scheduled appointment. */
export function VisitActions({ visit: v, onCancelled }: { visit: ActiveVisit; onCancelled?: (vacancyId: string | null) => void }) {
  const [cancelling, setCancelling] = useState(false);
  const [reason, setReason] = useState('PATIENT_OTHER');
  const act = useAction<{ vacancyId: string | null }>({ invalidate: AFTER_VISIT });
  const record = useQuery({ queryKey: ['record', v.patientId], queryFn: () => api<PatientRecord>(`/patients/${v.patientId}/record`) });
  const waiting = useQuery({ queryKey: ['waitlist'], queryFn: () => api<{ doctorId: string; status: string }[]>('/waitlist'), enabled: cancelling });
  const patient = record.data?.patient;
  const messages = patient?.messages === 'ON';
  const first = firstName(v.patientName);
  const started = new Date(v.startAt) <= serverNow();
  const reminder = addMinutes(v.startAt, -60);
  const told = (what: string) => say(messages ? `${what} ${first} gets a WhatsApp message.` : `${what} Please tell ${first}; they do not get WhatsApp messages.`);
  const someoneWaits = waiting.data?.some((e) => e.doctorId === v.doctorId && e.status === 'ACTIVE');
  const next = started ? 'The appointment stays on the day as cancelled.'
    : reason === 'DOCTOR_UNAVAILABLE' ? 'Nobody else is offered this time.'
      : someoneWaits ? `Next you choose who to ask from ${v.doctorName}’s waiting list.` : 'The time becomes free for someone else.';

  if (cancelling) {
    return (
      <Box sx={{ mt: 4 }}>
        <Typography variant="h3">Why is it cancelled?</Typography>
        <Choices label="Why is it cancelled?" value={reason} onChange={setReason} options={CANCEL_REASONS.filter(([code]) => started || code !== 'DID_NOT_COME')} />
        <Typography color="textSecondary" sx={{ my: 2.5 }}>{next}</Typography>
        {act.isError && <Alert severity="error" sx={{ mb: 2 }}>{errorText(act.error)}</Alert>}
        <Stack direction="row" sx={{ gap: 1.5, flexWrap: 'wrap' }}>
          <Button variant="contained" color="error" disabled={act.isPending} onClick={() => act.mutate(
            { path: `/appointments/${v.id}/cancel`, json: { reasonCode: reason, version: v.version } },
            { onSuccess: (r) => { if (reason === 'DID_NOT_COME') say('Cancelled.'); else told('Cancelled.'); setCancelling(false); onCancelled?.(r.vacancyId); } })}>Cancel appointment</Button>
          <Button variant="outlined" onClick={() => setCancelling(false)}>Keep it</Button>
        </Stack>
      </Box>
    );
  }
  return (
    <>
      <Typography color="textSecondary" sx={{ mt: 1.75 }}>
        {patient && !messages ? `${first} does not get WhatsApp messages${patient.whatsappNumber ? `. Their number is ${patient.whatsappNumber}` : ''}.`
          : messages && reminder > serverNow() ? `A WhatsApp reminder goes out one hour before, at ${timeIst(reminder.toISOString())}.` : ''}
      </Typography>
      {act.isError && <Alert severity="error" sx={{ mt: 2 }}>{errorText(act.error)}</Alert>}
      <Stack sx={{ gap: 1.25, mt: 3.5 }}>
        {started && <Button variant="contained" disabled={act.isPending} onClick={() => act.mutate(
          { path: `/appointments/${v.id}/transition`, json: { targetState: 'COMPLETED', version: v.version } }, { onSuccess: () => told('Completed.') })}>Mark as completed</Button>}
        {!started && v.status === 'BOOKED' && <Button variant="outlined" component={RouterLink} to={`/find?doctorId=${v.doctorId}&moveFrom=${v.id}&patientId=${v.patientId}`}>Move to another time</Button>}
        <Button variant="outlined" component={RouterLink} to={`/admin/patients/${v.patientId}`}>History, reports and bills</Button>
        <Button variant="outlined" color="error" onClick={() => { act.reset(); setReason(started ? 'DID_NOT_COME' : 'PATIENT_OTHER'); setCancelling(true); }}>Cancel appointment</Button>
      </Stack>
    </>
  );
}

const STANDING: Record<string, string> = { SAID_NO: 'Said no to this time', BUSY: 'Has something else at this time', NOT_POSSIBLE: 'Waiting for other days', NO_ANSWER: 'Asked before, no answer' };
const COMES: Record<string, string> = { 'Any time': 'Can come any time', Morning: 'Can come in the morning', Afternoon: 'Can come in the afternoon', 'Some times': 'Can come at some times' };

/** A cancelled time: pick a person from this doctor's waiting list, ask on WhatsApp, and wait. Only a yes schedules it. */
export function RefillTime({ vacancyId, doctorName, onBook }: { vacancyId: string; doctorName: string; onBook?: () => void }) {
  const key = ['candidates', vacancyId];
  const refill = useQuery({ queryKey: key, queryFn: () => api<Refill>(`/admin/vacancies/${vacancyId}/candidates`), refetchInterval: 10_000 });
  const [chosen, setChosen] = useState('');
  const act = useAction({ invalidate: AFTER_VISIT });
  const r = refill.data;
  if (!r) return refill.isError ? <ErrorNote error={refill.error} onRetry={() => refill.refetch()} /> : <Loading />;
  const ready = r.candidates.filter((c) => c.standing === 'READY' || c.standing === 'NO_ANSWER');
  const pick = ready.find((c) => c.entryId === chosen) ?? ready[0];

  if (r.status === 'FILLED') return <Typography sx={{ mt: 3 }}>This time is taken again.</Typography>;
  if (r.asked) {
    const a = r.asked;
    const first = firstName(a.name);
    return (
      <>
        <Box sx={{ bgcolor: tokens.celadon2, borderRadius: '24px', p: 3, mt: 3.5 }}>
          <Typography variant="h3">Waiting for {first} to answer</Typography>
          <Typography color="textSecondary" sx={{ mt: 0.75 }}>
            {a.channel === 'CALL' ? <>Phone {first} and record the answer under <RouterLink to="/admin/tasks">Calls</RouterLink>. A yes schedules this time.</>
              : <>Asked {a.channel === 'WHATSAPP' ? 'on WhatsApp' : 'in the app'} at {timeIst(a.askedAt)}. A yes schedules this time by itself. The question ends in <TimeLeft until={a.expiresAt} />.</>}
          </Typography>
          <Button variant="text" sx={{ mt: 1 }} disabled={act.isPending} onClick={() => act.mutate({ path: `/admin/offers/${a.offerId}/take-back` },
            { onSuccess: () => say(`${first} no longer has the question.`), onError: () => refill.refetch() })}>Ask someone else instead</Button>
        </Box>
        {act.isError && <Alert severity="error" sx={{ mt: 2 }}>{errorText(act.error)}</Alert>}
        {a.channel === 'WHATSAPP' && <PracticePhone patientId={a.patientId} first={first}
          onAnswer={(yes) => say(yes ? `${first} said yes and is scheduled.` : `${first} cannot come. Choose someone else.`)} />}
      </>
    );
  }
  if (!pick) {
    return (
      <>
        <Typography color="textSecondary" sx={{ mt: 2.5 }}>{r.candidates.length ? 'Nobody else on the waiting list can be asked about this time.' : `Nobody is waiting for ${doctorName}.`}
          {r.status === 'PUBLIC' && ' The time is free for everyone.'}</Typography>
        {r.open && onBook && <Button variant="contained" fullWidth sx={{ mt: 2.5 }} onClick={onBook}>Book someone else</Button>}
      </>
    );
  }
  return (
    <>
      <Typography variant="h3" sx={{ mt: 4 }}>Who should get this time?</Typography>
      <Typography color="textSecondary" sx={{ mb: 1 }}>{doctorName}’s waiting list</Typography>
      <RadioGroup value={pick.entryId} onChange={(e) => setChosen(e.target.value)} aria-label="Who should get this time?">
        {r.candidates.map((c) => (
          <FormControlLabel key={c.entryId} value={c.entryId} control={<Radio />} disabled={!ready.includes(c)}
            sx={{ m: 0, ml: -1.25, minHeight: 68, borderBottom: `1px solid ${tokens.line}` }}
            label={<><Box component="span" sx={{ display: 'block', fontSize: 18 }}>{c.name}</Box>
              <Box component="span" sx={{ fontSize: 14, color: tokens.ink2 }}>{STANDING[c.standing] ?? COMES[whenWord(c.localWindows)]}{c.purpose && `, ${c.purpose.charAt(0).toLowerCase()}${c.purpose.slice(1)}`}</Box></>} />
        ))}
      </RadioGroup>
      {act.isError && <Alert severity="error" sx={{ mt: 2 }}>{errorText(act.error)}</Alert>}
      <Button variant="contained" fullWidth sx={{ mt: 3.5 }} disabled={act.isPending} onClick={() => act.mutate(
        { path: `/admin/vacancies/${vacancyId}/ask`, json: { waitEntryId: pick.entryId } },
        { onSuccess: () => say(`${firstName(pick.name)} has the question.`), onError: () => refill.refetch() })}>{pick.whatsappNumber ? `Ask ${firstName(pick.name)} on WhatsApp` : `Ask ${firstName(pick.name)} by phone`}</Button>
      <Typography color="textSecondary" sx={{ mt: 1.75 }}>The time stays cancelled until they say yes.</Typography>
      {onBook && <Button variant="text" sx={{ mt: 1 }} onClick={onBook}>Book someone who is not on the list</Button>}
    </>
  );
}

/** While WhatsApp is simulated, the patient's phone is shown here so the answer can be tried. Never shown with real WhatsApp. */
function PracticePhone({ patientId, first, onAnswer }: { patientId: string; first: string; onAnswer: (yes: boolean) => void }) {
  const chats = useQuery({ queryKey: ['chats'], queryFn: () => api<{ simulated: boolean; items: Chat[] }>('/admin/whatsapp/chats') });
  const simulated = chats.data?.simulated ?? false;
  const bubbles = useQuery({ queryKey: ['chat', patientId], queryFn: () => api<Bubble[]>(`/admin/whatsapp/chats/${patientId}`), enabled: simulated, refetchInterval: 2_000 });
  const tap = useAction({ invalidate: AFTER_VISIT });
  const question = bubbles.data?.findLast((b) => b.buttons.length > 0 && !b.answered);
  if (!simulated) return null;
  const answer = (button: 'ACCEPT' | 'DECLINE') => tap.mutate({ path: `/admin/whatsapp/chats/${patientId}/tap`, json: { messageId: question?.id, button } },
    { onSuccess: () => onAnswer(button === 'ACCEPT') });
  const waiting = !question || question.status === 'QUEUED';
  return (
    <Box component="section" aria-label={`WhatsApp on the phone of ${first}`} sx={{ border: `1px solid ${tokens.line}`, borderRadius: '24px', overflow: 'hidden', mt: 3, flex: 'none' }}>
      <Box sx={{ bgcolor: tokens.pine, color: '#fff', px: 2.5, py: 1.5 }}>
        <Typography>{first}’s phone</Typography>
        <Typography variant="body2" sx={{ color: tokens.onPine }}>Practice view, answer as the patient</Typography>
      </Box>
      <Box sx={{ bgcolor: tokens.celadon2, p: 2.5 }}>
        <Box sx={{ bgcolor: '#fff', borderRadius: '18px', px: 2, py: 1.5 }}>{question?.text ?? 'The message is on its way.'}</Box>
        <Stack direction="row" sx={{ gap: 1, mt: 1 }}>
          <Button variant="outlined" size="small" sx={{ flex: 1, bgcolor: '#fff' }} disabled={waiting || tap.isPending} onClick={() => answer('ACCEPT')}>Yes, I can come</Button>
          <Button variant="outlined" size="small" sx={{ flex: 1, bgcolor: '#fff' }} disabled={waiting || tap.isPending} onClick={() => answer('DECLINE')}>No, I cannot</Button>
        </Stack>
        {tap.isError && <Alert severity="error" sx={{ mt: 2 }}>{errorText(tap.error)}</Alert>}
      </Box>
    </Box>
  );
}
