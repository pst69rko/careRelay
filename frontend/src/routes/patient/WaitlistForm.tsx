import { useState } from 'react';
import { useMutation, useQuery } from '@tanstack/react-query';
import { Alert, Box, Button, Stack, TextField, Typography } from '@mui/material';
import { api } from '../../api/client';
import type { Doctor, PatientRecord, VisitDetail, WaitEntry } from '../../api/types';
import { useAction } from '../../api/useAction';
import { DateField } from '../../components/Calendar';
import { PatientPicker, isComplete, useSavedPatient, type PatientChoice } from '../../components/PatientPicker';
import { say } from '../../components/toast';
import { Pick, Segmented, SidePanel, TimePick, errorText } from '../../components/ui';
import { WEEKDAYS, addDays, istDate, todayIst, dayAt } from '../../time/ist';
import { tokens } from '../../theme';

const NOTICE = [20, 60, 120, 1440];

export function noticeLabel(minutes: number): string {
  if (minutes === 1440) return 'one day before';
  if (minutes >= 60 && minutes % 60 === 0) return `${minutes / 60} ${minutes === 60 ? 'hour' : 'hours'} before`;
  return `${minutes} minutes before`;
}

/**
 * Join a list, ask for something earlier than a booked visit, or change an entry (F24, F25). Every entry names a
 * doctor (decision D4).
 */
export function WaitlistForm({ entry, staff = false, doctorId: givenDoctor = '', originalVisitId = '', patientId = '', onClose }: {
  entry?: WaitEntry; staff?: boolean; doctorId?: string; originalVisitId?: string; patientId?: string; onClose: () => void;
}) {
  const today = todayIst();
  const doctors = useQuery({ queryKey: ['doctors', ''], queryFn: () => api<Doctor[]>('/doctors') });
  const original = useQuery({ queryKey: ['visit', originalVisitId], queryFn: () => api<VisitDetail>(`/appointments/${originalVisitId}`), enabled: !!originalVisitId });
  const current = original.data?.visit ?? entry?.originalVisit;
  const [doctorId, setDoctorId] = useState(givenDoctor);
  const [range, setRange] = useState(entry ? { from: entry.from, to: entry.to } : null);
  const [notice, setNotice] = useState(entry?.noticeMinutes ?? 60);
  const [chosen, setChannel] = useState<WaitEntry['channel'] | null>(entry?.channel ?? null);
  const [purpose, setPurpose] = useState('');
  const [windows, setWindows] = useState(entry?.localWindows.map((w) => ({ ...w, from: w.from.slice(0, 5), to: w.to.slice(0, 5) })) ?? []);
  const [who, setWho] = useState<PatientChoice | null>(null);
  const saved = useSavedPatient();
  const given = useQuery({ queryKey: ['record', patientId], queryFn: () => api<PatientRecord>(`/patients/${patientId}/record`), enabled: staff && !!patientId });
  // the clinic reaches a patient on WhatsApp when they agreed to it, and by phone otherwise
  const agreed = who?.kind === 'known' ? who.patient.messages === 'ON' : who ? who.consent : given.data?.patient.messages === 'ON';
  const channel = !staff ? chosen ?? 'INBOX' : chosen === 'CALL' || !agreed ? 'CALL' : 'WHATSAPP';
  const send = useAction<WaitEntry>({
    invalidate: [['waitlist'], ['visits'], ['visit']],
    onSuccess: () => {
      say(entry ? 'Changes saved.' : originalVisitId ? 'Done. Earlier times are offered as they open.' : staff ? 'The patient is on the list.' : 'You are on the list.');
      onClose();
    },
  });
  const save = useMutation({
    mutationFn: async () => {
      const id = staff ? patientId || original.data?.visit.patientId || (who ? (await saved(who)).id : undefined) : undefined;
      return send.mutateAsync(entry
        ? { path: `/waitlist/${entry.id}`, method: 'PATCH', json: { ...details, version: entry.version } }
        : { path: '/waitlist', json: { ...details, doctorId: doctorId || undefined, originalVisitId: originalVisitId || undefined, patientId: id,
          purpose: purpose.trim() || undefined } });
    },
  });

  const { from, to } = range ?? { from: today, to: current && istDate(current.startAt) >= today ? istDate(current.startAt) : addDays(today, 14) };
  const setWindow = (i: number, change: Partial<(typeof windows)[number]>) => setWindows(windows.map((w, j) => (j === i ? { ...w, ...change } : w)));
  const earlier = !!originalVisitId || entry?.type === 'EARLIER';
  const needsPatient = staff && !patientId && !originalVisitId;
  const details = { dateRange: { from, to }, noticeMinutes: notice, channel, localWindows: windows };
  const label = entry ? 'Save changes' : earlier ? 'Ask for an earlier time' : 'Join the list';

  return (
    <SidePanel title={entry ? 'Change what you asked for' : earlier ? 'Ask for an earlier time' : 'Join a waiting list'} onClose={onClose} width={560}>
      {current && (
        <Typography color="textSecondary" sx={{ mt: 2 }}>
          {staff ? 'The patient keeps' : 'You keep'} {dayAt(current.startAt)} unless {staff ? 'they' : 'you'} accept something earlier.
        </Typography>
      )}
      <Stack component="form" sx={{ gap: 3, mt: 3 }} onSubmit={(e) => { e.preventDefault(); save.mutate(); }}>
        {needsPatient && <PatientPicker value={who} onChange={setWho} />}
        {staff && patientId && !earlier && <Typography sx={{ fontSize: 18 }}>For {given.data?.patient.alias}</Typography>}
        {staff && !earlier && <TextField label="Reason for the visit" required value={purpose} onChange={(e) => setPurpose(e.target.value)} slotProps={{ htmlInput: { maxLength: 200 } }} />}
        {!entry && !earlier && <Pick label="Doctor" value={doctorId} onChange={setDoctorId}
          options={[['', 'Choose a doctor'], ...(doctors.data ?? []).map((d): [string, string] => [d.id, `${d.displayName}, ${d.specialty}`])]} />}
        <DateField range label="Days that work" value={from} to={to} min={today} max={addDays(today, 120)} onPick={(a, b) => setRange({ from: a, to: b })}
          quick={{ label: 'Next two weeks', from: today, to: addDays(today, 14) }} />
        <Pick label="Tell me at least" value={String(notice)} onChange={(v) => setNotice(Number(v))}
          options={[...new Set([...NOTICE, notice])].sort((a, b) => a - b).map((n): [string, string] => [String(n), noticeLabel(n)])} />
        <Box>
          <Typography variant="body2" color="textSecondary" sx={{ mb: 1 }}>How should we reach {staff ? 'them' : 'you'}?</Typography>
          <Segmented label="How to reach you" value={channel} onChange={setChannel} 
            options={staff ? [...(agreed ? [['WHATSAPP', 'WhatsApp'] as ['WHATSAPP', string]] : []), ['CALL', 'Phone call']] : [['INBOX', 'Inbox message'], ['CALL', 'Phone call']]} />
        </Box>
        <Box>
          <Typography variant="body2" color="textSecondary">Times that suit {staff ? 'them' : 'me'}</Typography>
          {windows.map((w, i) => (
            <Box key={i} role="group" aria-label={`Time window ${i + 1}`} sx={{ display: 'grid', gridTemplateColumns: { xs: '1fr 1fr', sm: '1.5fr 1fr 1fr auto' },
              gap: '4px 20px', alignItems: 'end', py: 1.5, borderBottom: `1px solid ${tokens.line}` }}>
              <Box sx={{ gridColumn: { xs: '1 / -1', sm: 'auto' } }}>
                <Pick bare label="Day" value={String(w.weekday)} onChange={(v) => setWindow(i, { weekday: Number(v) })}
                  options={WEEKDAYS.slice(1).map((d, k): [string, string] => [String(k + 1), d])} />
              </Box>
              <TimePick bare label="From" value={w.from} onChange={(v) => setWindow(i, { from: v })} />
              <TimePick bare label="To" value={w.to} onChange={(v) => setWindow(i, { to: v })} />
              <Button variant="text" onClick={() => setWindows(windows.filter((_, j) => j !== i))}>Remove</Button>
            </Box>
          ))}
          <Button variant="text" onClick={() => setWindows([...windows, { weekday: 1, from: '09:00', to: '12:00' }])}>Add a time window</Button>
          {windows.length === 0 && <Typography variant="body2" color="textSecondary">With none added, any time of day is fine.</Typography>}
        </Box>
        {save.isError && <Alert severity="error">{errorText(save.error)}</Alert>}
        <Button type="submit" variant="contained" disabled={save.isPending || (!entry && !doctorId) || (needsPatient && !isComplete(who)) || (staff && !earlier && !purpose.trim())}>{label}</Button>
      </Stack>
    </SidePanel>
  );
}
