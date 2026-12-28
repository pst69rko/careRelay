import { useState } from 'react';
import { useMutation, useQuery } from '@tanstack/react-query';
import { Alert, Box, Button, Stack, TextField, Typography } from '@mui/material';
import { api } from '../../api/client';
import type { WaitEntry } from '../../api/types';
import { useAction } from '../../api/useAction';
import { PatientPicker, isComplete, useSavedPatient, type PatientChoice } from '../../components/PatientPicker';
import { say } from '../../components/toast';
import { Pick, Row, Rows, SidePanel, errorText } from '../../components/ui';
import { addDays, dayLabel, todayIst } from '../../time/ist';
import { WHEN, firstName, whenWord, windowsFor, type WhenChoice } from '../../words';

const WAIT_DAYS = 28; // someone added at the desk waits this long, unless they get a time or are removed

/** Everyone who waits for a doctor, by doctor, for one day. */
export function useWaiting(day: string) {
  const list = useQuery({ queryKey: ['waitlist'], queryFn: () => api<WaitEntry[]>('/waitlist'), refetchInterval: 60_000 });
  return (doctorId: string) => (list.data ?? []).filter((e) => e.doctorId === doctorId && e.status === 'ACTIVE' && e.from <= day && day <= e.to)
    .sort((a, b) => a.joinedAt.localeCompare(b.joinedAt));
}

/** One doctor's waiting list: who, when they can come, and why. */
export function WaitingListPanel({ doctorId, doctorName, day, entries, onClose }: {
  doctorId: string; doctorName: string; day: string; entries: WaitEntry[]; onClose: () => void;
}) {
  const [adding, setAdding] = useState(false);
  const remove = useAction({ invalidate: [['waitlist'], ['candidates'], ['vacancies']] });
  const title = day === todayIst() ? 'Waiting list for today' : `Waiting list for ${dayLabel(day)}`;
  return (
    <SidePanel title={doctorName} onClose={onClose}>
      <Typography color="textSecondary" sx={{ mt: 1, mb: 2.5 }}>{title}</Typography>
      {adding ? <AddToList doctorId={doctorId} day={day} onDone={() => setAdding(false)} /> : <>
        {entries.length === 0 && <Typography color="textSecondary" sx={{ py: 2 }}>Nobody is waiting.</Typography>}
        {remove.isError && <Alert severity="error" sx={{ mb: 2 }}>{errorText(remove.error)}</Alert>}
        {entries.length > 0 && (
          <Rows label={title}>
            {entries.map((e) => (
              <Row key={e.id} sx={{ py: 2, flexWrap: 'nowrap' }}>
                <Box sx={{ flex: 1 }}>
                  <Typography sx={{ fontSize: 18 }}>{e.patientAlias}</Typography>
                  <Typography color="textSecondary">{e.whatsappNumber ?? 'No WhatsApp number'}</Typography>
                  <Typography color="textSecondary">{[whenWord(e.localWindows), e.type === 'EARLIER' ? 'has a later visit' : e.purpose].filter(Boolean).join(', ')}</Typography>
                  {e.pendingOfferId && <Typography color="secondary">Asked, no answer yet</Typography>}
                </Box>
                <Button variant="text" aria-label={`Remove ${e.patientAlias}`} disabled={remove.isPending} onClick={() => remove.mutate({ path: `/waitlist/${e.id}`, method: 'DELETE' },
                  { onSuccess: () => say(`${firstName(e.patientAlias)} is off the list.`) })}>Remove</Button>
              </Row>
            ))}
          </Rows>
        )}
        {day >= todayIst() && <Button variant="contained" fullWidth sx={{ mt: 3.5, flex: 'none' }} onClick={() => setAdding(true)}>Add someone</Button>}
      </>}
    </SidePanel>
  );
}

function AddToList({ doctorId, day, onDone }: { doctorId: string; day: string; onDone: () => void }) {
  const [who, setWho] = useState<PatientChoice | null>(null);
  const [purpose, setPurpose] = useState('');
  const [when, setWhen] = useState<WhenChoice>('ANY');
  const saved = useSavedPatient();
  const send = useAction<WaitEntry>({ invalidate: [['waitlist'], ['candidates'], ['vacancies']] });
  const add = useMutation({
    mutationFn: async () => {
      const p = await saved(who!);
      setWho({ kind: 'known', patient: p });
      await send.mutateAsync({ path: '/waitlist', json: { doctorId, patientId: p.id, dateRange: { from: day, to: addDays(day, WAIT_DAYS) }, localWindows: windowsFor(when),
        purpose: purpose.trim(), channel: p.messages === 'ON' ? 'WHATSAPP' : 'CALL' } });
      return p;
    },
    onSuccess: (p) => { say(`${p.alias} is on the waiting list.`); onDone(); },
  });
  return (
    <Stack component="form" sx={{ gap: 3 }} onSubmit={(e) => { e.preventDefault(); add.mutate(); }}>
      <PatientPicker value={who} onChange={setWho} />
      <TextField label="Reason for the visit" required value={purpose} onChange={(e) => setPurpose(e.target.value)} slotProps={{ htmlInput: { maxLength: 200 } }} />
      <Pick label="When they can come" value={when} onChange={(v) => setWhen(v as WhenChoice)} options={WHEN} />
      {add.isError && <Alert severity="error">{errorText(add.error)}</Alert>}
      <Button type="submit" variant="contained" disabled={add.isPending || !isComplete(who) || !purpose.trim()}>Add to the list</Button>
      <Button variant="text" sx={{ alignSelf: 'center' }} onClick={onDone}>Go back</Button>
    </Stack>
  );
}
