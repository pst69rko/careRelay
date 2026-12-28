import { useState } from 'react';
import { useMutation, useQuery } from '@tanstack/react-query';
import { Alert, Box, Button, Stack, TextField, Typography } from '@mui/material';
import { api } from '../../api/client';
import type { Doctor, SlotItem, SlotPage, WalkIn } from '../../api/types';
import { useAction } from '../../api/useAction';
import { PatientPicker, isComplete, useSavedPatient, type PatientChoice } from '../../components/PatientPicker';
import { say } from '../../components/toast';
import { Empty, ErrorNote, Loading, PageHeader, Pick, Popup, Row, Rows, Status, TimePill, display, errorText } from '../../components/ui';
import { timeIst, todayIst } from '../../time/ist';
import { DeskTabs } from './DeskTabs';

/** /admin/walkins (F44, P1): arrivals without a booking, in order. Giving a time uses a normal hold and confirm. */
export function WalkIns() {
  const queue = useQuery({ queryKey: ['walkins'], queryFn: () => api<{ items: WalkIn[] }>('/admin/walkins') });
  const [adding, setAdding] = useState(false);
  const [giving, setGiving] = useState<WalkIn | null>(null);
  const leave = useAction({ invalidate: [['walkins']], onSuccess: () => say('Recorded that they left.') });
  const items = queue.data?.items ?? [];
  const waiting = items.filter((w) => w.status === 'WAITING');

  return (
    <>
      <PageHeader tight title="Front desk" actions={<Button variant="contained" onClick={() => setAdding(true)}>Add a walk-in</Button>} />
      <DeskTabs />
      {queue.isLoading && <Loading />}
      <ErrorNote error={queue.error ?? leave.error} />
      {queue.data && items.length === 0 && <Empty title="Nobody is waiting">Add a patient who arrives without a booking.</Empty>}
      {items.length > 0 && (
        <>
          <Typography color="textSecondary" sx={{ mb: 3 }}>In order of arrival. If a time is taken first, the patient keeps their place.</Typography>
          <Rows label="Walk-ins">
            {items.map((w) => {
              const place = waiting.indexOf(w) + 1;
              return (
                <Row key={w.id} sx={{ py: 3.5 }}>
                  <Box component="span" sx={{ ...display, fontSize: 40, width: 64 }}>{place || ''}</Box>
                  <Box sx={{ flex: '1 1 220px' }}>
                    <Typography sx={{ fontSize: 20 }}>{w.patientAlias}</Typography>
                    <Typography color="textSecondary">Arrived {timeIst(w.arrivedAt)}, {w.doctorName ? `prefers ${w.doctorName}` : 'any doctor'}{w.note && `. ${w.note}`}</Typography>
                  </Box>
                  {place ? <>
                    <Button variant="contained" size="small" onClick={() => setGiving(w)}>Give a time</Button>
                    <Button variant="text" disabled={leave.isPending} onClick={() => leave.mutate({ path: `/admin/walkins/${w.id}/leave` })}>They left</Button>
                  </> : <Status word={w.assignedStartAt ? [`Has ${timeIst(w.assignedStartAt)}`, 'on'] : ['Left', 'quiet']} />}
                </Row>
              );
            })}
          </Rows>
        </>
      )}
      {adding && <AddWalkIn onClose={() => setAdding(false)} />}
      {giving && <GiveTime walkIn={giving} onClose={() => setGiving(null)} />}
    </>
  );
}

function AddWalkIn({ onClose }: { onClose: () => void }) {
  const doctors = useQuery({ queryKey: ['doctors', ''], queryFn: () => api<Doctor[]>('/doctors') });
  const [who, setWho] = useState<PatientChoice | null>(null);
  const saved = useSavedPatient();
  const [doctorId, setDoctorId] = useState('');
  const [note, setNote] = useState('');
  const send = useAction({ invalidate: [['walkins']] });
  const add = useMutation({
    mutationFn: async () => {
      const p = await saved(who!);
      setWho({ kind: 'known', patient: p });
      await send.mutateAsync({ path: '/admin/walkins', json: { patientId: p.id, doctorId: doctorId || undefined, note: note.trim() || undefined } });
      return p;
    },
    onSuccess: (p) => { say(`${p.alias} is in the queue.`); onClose(); },
  });
  return (
    <Popup title="Add a walk-in" onClose={onClose} closable={false}>
      <Stack component="form" sx={{ gap: 3, mt: 3 }} onSubmit={(e) => { e.preventDefault(); add.mutate(); }}>
        <PatientPicker value={who} onChange={setWho} />
        <Pick label="Preferred doctor" value={doctorId} onChange={setDoctorId} options={[['', 'Any doctor'], ...(doctors.data ?? []).map((d): [string, string] => [d.id, d.displayName])]} />
        <TextField label="Reason for the visit" value={note} onChange={(e) => setNote(e.target.value)} />
        {add.isError && <Alert severity="error">{errorText(add.error)}</Alert>}
        <Stack direction="row" sx={{ gap: 1.5, flexWrap: 'wrap' }}>
          <Button type="submit" variant="contained" disabled={add.isPending || !isComplete(who)}>Add to queue</Button>
          <Button variant="outlined" onClick={onClose}>Not now</Button>
        </Stack>
      </Stack>
    </Popup>
  );
}

function GiveTime({ walkIn, onClose }: { walkIn: WalkIn; onClose: () => void }) {
  const free = useQuery({ queryKey: ['slots', 'today', walkIn.doctorId],
    queryFn: () => api<SlotPage>(`/slots?date=${todayIst()}${walkIn.doctorId ? `&doctorId=${walkIn.doctorId}` : ''}`) });
  const assign = useAction({ invalidate: [['walkins'], ['slots'], ['board']] });
  const byDoctor = new Map<string, SlotItem[]>();
  free.data?.items.forEach((s) => byDoctor.set(s.doctorName, [...(byDoctor.get(s.doctorName) ?? []), s]));
  const give = (s: SlotItem) => assign.mutate({ path: `/admin/walkins/${walkIn.id}/assign`, json: { slotId: s.id } }, {
    onSuccess: () => { say(`${walkIn.patientAlias} has ${timeIst(s.startAt)} with ${s.doctorName}.`); onClose(); },
    onError: () => free.refetch(),
  });
  return (
    <Popup title={`A time for ${walkIn.patientAlias}`} onClose={onClose}>
      {free.isLoading && <Loading />}
      <ErrorNote error={free.error} />
      {assign.isError && <Alert severity="warning" sx={{ mt: 2 }}>{errorText(assign.error)} {walkIn.patientAlias} keeps their place.</Alert>}
      {free.data && byDoctor.size === 0 && <Typography color="textSecondary" sx={{ mt: 2 }}>No free times left today{walkIn.doctorName && ` with ${walkIn.doctorName}`}.</Typography>}
      {[...byDoctor].map(([name, list]) => (
        <Box key={name}>
          <Typography variant="h3" sx={{ mt: 3, mb: 1.5 }}>{name}</Typography>
          <Stack direction="row" sx={{ gap: 1.5, flexWrap: 'wrap' }}>
            {list.map((s) => <TimePill key={s.id} time={timeIst(s.startAt)} label={`${timeIst(s.startAt)} with ${name}`} disabled={assign.isPending} onClick={() => give(s)} />)}
          </Stack>
        </Box>
      ))}
    </Popup>
  );
}
